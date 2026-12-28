package nl.pe1mew.ctfdemo;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

/** Takes a token off a card: read, verify, save as pending, empty the card, confirm. */
public final class Capture {
    /** What the phone remembers. Every call must be stored for good before it returns. */
    public interface Store {
        byte[] pending(String uid);
        /** Forget a pending token that someone else turned out to have taken. */
        void dropPending(String uid);
        void setPending(String uid, byte[] token);
        boolean isCollected(String serial);
        /** Keeps the token for the hand-in and drops the pending entry, in one step. */
        void collect(String serial, String uid, byte[] token);
    }

    public interface Steps {
        void step(String text);
    }

    /** The token or card was refused; the message is meant for the player. */
    public static final class Refused extends Exception {
        /** Not a problem: the card just has no token on it. */
        public final boolean emptyCard;

        Refused(String message) {
            this(message, false);
        }

        Refused(String message, boolean emptyCard) {
            super(message);
            this.emptyCard = emptyCard;
        }
    }

    static final int ONBOARDED = 0x42;
    static final int FILE_NO = 3, FILE_SIZE = 128;
    static final int FIELDS_SIZE = 25, TOKEN_SIZE = FIELDS_SIZE + 64;
    static final int RECEIPT_SIZE = 26 + 64;

    private final byte[] tokenFileKey;
    private final PublicKey teamKey;
    private final int team;

    public Capture(byte[] tokenFileKey, byte[] teamPublicKey, int team) throws GeneralSecurityException {
        if (tokenFileKey.length != 16) {
            throw new GeneralSecurityException("token file key has the wrong size");
        }
        this.tokenFileKey = tokenFileKey;
        this.teamKey = decodeKey(teamPublicKey);
        this.team = team;
    }

    /** Returns a description of the captured token. An IOException means: tap the card again. */
    public String run(Ntag424.Link link, byte[] uid, Store store, Steps steps)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Refused {
        String uidText = Ntag424.hex(uid);
        Ntag424 card = new Ntag424(link);
        CardStatus shown = CardStatus.read(card);
        if (!shown.gameCard) {
            throw new Refused("This card is not onboarded");
        }
        byte[] key = Ntag424.cmac(tokenFileKey, Ntag424.join(new byte[]{1}, uid, new byte[]{3}));
        try {
            card.login(3, key);
        } catch (Ntag424.CardException e) {
            if (e.status == 0x91AE) {
                throw new Refused("This card belongs to another game");
            }
            throw e;
        }
        steps.step("Card is genuine");

        byte[] contents = card.read(FILE_NO, FILE_SIZE);
        byte[] pending = store.pending(uidText);
        int length = contents[0] & 0xFF;
        if (length == RECEIPT_SIZE && pending != null && serial(pending).equals(receiptSerial(contents))) {
            // Our tap failed before the card was emptied, and then a flag took the token.
            store.dropPending(uidText);
            pending = null;
        }
        if (length == 0 || length == RECEIPT_SIZE) {  // a flag's receipt stays on the card for the issuer
            if (pending == null) {
                shown.markEmpty(card);
                throw new Refused("This card is empty", true);
            }
            // An earlier tap emptied the card, but the connection broke before we heard so.
            steps.step("Card was already emptied by the previous tap");
            store.collect(serial(pending), uidText, pending);
            shown.markEmpty(card);
            return describe(pending);
        }
        if (length != TOKEN_SIZE) {
            throw new Refused("The card holds something that is not a token");
        }
        byte[] token = Arrays.copyOfRange(contents, 1, 1 + length);
        verify(token, uid);
        steps.step("Signature is valid and belongs to this card");
        if (store.isCollected(serial(token))) {
            throw new Refused("This token was already collected");
        }

        store.setPending(uidText, token);
        card.write(FILE_NO, new byte[FILE_SIZE]);
        if (!Arrays.equals(card.read(FILE_NO, FILE_SIZE), new byte[FILE_SIZE])) {
            throw new IOException("the card is not empty yet");
        }
        steps.step("Card is empty");
        store.collect(serial(token), uidText, token);
        shown.markEmpty(card);
        return describe(token);
    }

    void verify(byte[] token, byte[] uid) throws GeneralSecurityException, Refused {
        Signature check = Signature.getInstance("SHA256withECDSA");
        check.initVerify(teamKey);
        check.update(token, 0, FIELDS_SIZE);
        boolean valid;
        try {
            valid = check.verify(derSignature(token));
        } catch (java.security.SignatureException e) {
            valid = false;
        }
        if (!valid) {
            throw new Refused("The signature is not valid: forged or damaged token");
        }
        if (token[0] != 2 || (token[1] & 0xFF) != team) {
            throw new Refused("The token is for another team or game version");
        }
        if (!Arrays.equals(Arrays.copyOfRange(token, 10, 17), uid)) {
            throw new Refused("The token was copied from another card");
        }
    }

    public static String serial(byte[] token) {
        return (token[1] & 0xFF) + "-" + (ByteBuffer.wrap(token).getInt(2) & 0xFFFFFFFFL);
    }

    /** Number of the token that a receipt is for: team at byte 10, counter at 11, after the length byte. */
    private static String receiptSerial(byte[] contents) {
        return (contents[11] & 0xFF) + "-" + (ByteBuffer.wrap(contents).getInt(12) & 0xFFFFFFFFL);
    }

    static String describe(byte[] token) {
        ByteBuffer fields = ByteBuffer.wrap(token);
        java.text.DateFormat time = java.text.DateFormat.getTimeInstance();
        return "Team " + (token[1] & 0xFF) + ", token number " + (fields.getInt(2) & 0xFFFFFFFFL)
                + "\nIssued at " + time.format(new java.util.Date((fields.getInt(6) & 0xFFFFFFFFL) * 1000));
    }

    /** Java wants the two halves of the signature in DER form. */
    private static byte[] derSignature(byte[] token) {
        byte[] r = new BigInteger(1, Arrays.copyOfRange(token, FIELDS_SIZE, FIELDS_SIZE + 32)).toByteArray();
        byte[] s = new BigInteger(1, Arrays.copyOfRange(token, FIELDS_SIZE + 32, TOKEN_SIZE)).toByteArray();
        return Ntag424.join(new byte[]{0x30, (byte) (4 + r.length + s.length), 2, (byte) r.length}, r,
                new byte[]{2, (byte) s.length}, s);
    }

    static PublicKey decodeKey(byte[] point) throws GeneralSecurityException {
        if (point.length != 65 || point[0] != 4) {
            throw new GeneralSecurityException("team key has the wrong format");
        }
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        ECPoint w = new ECPoint(new BigInteger(1, Arrays.copyOfRange(point, 1, 33)),
                new BigInteger(1, Arrays.copyOfRange(point, 33, 65)));
        return KeyFactory.getInstance("EC").generatePublic(
                new ECPublicKeySpec(w, parameters.getParameterSpec(ECParameterSpec.class)));
    }
}
