package nl.pe1mew.ctfdemo;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** One encrypted, signed message to the Master and its answer. See PROTOCOL.md. */
public final class Exchange {
    public static final int COUNTED = 1, ALREADY_COUNTED = 2, REFUSED = 3;
    public static final int COLLECTOR = 1, HUNTER = 2;
    /** Reasons why the Master refuses a whole message. */
    public static final int NOT_UNDERSTOOD = 1, NOT_SIGNED = 2, NO_GRANT = 3, NOT_READABLE = 4, MASTER_PROBLEM = 5;
    private static final int REFUSAL = 0;
    public static final int MAX_TOKENS = 500;
    static final int CHUNK = 500;
    private static final int HAND_IN = 2, JOIN = 3, JOINED = 1;
    private static final int GRANT_FIELDS = 72, GRANT_SIZE = GRANT_FIELDS + 64;
    /** For our message; safe, because its key encrypts exactly one message. Answers bring their own. */
    private static final byte[] NONCE = new byte[12];

    private final byte[] message, answerKey;

    public Exchange(byte[] masterKey, byte[] content, Identity phone) throws GeneralSecurityException {
        this(masterKey, content, phone, newKeys());
    }

    /** Only tests choose the message key themselves. */
    public Exchange(byte[] masterKey, byte[] content, Identity phone, KeyPair keys)
            throws GeneralSecurityException {
        byte[] messageKey = encode((ECPublicKey) keys.getPublic());
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(keys.getPrivate());
        agreement.doPhase(Capture.decodeKey(masterKey), true);
        byte[] derived = hkdf(agreement.generateSecret(), Ntag424.join(ascii("ctfdemo-keys-2"), messageKey, masterKey));
        answerKey = Arrays.copyOfRange(derived, 32, 64);
        byte[] signature = phone.sign(Ntag424.join(ascii("ctfdemo-message-2"), messageKey, masterKey, content));
        byte[] sealed = gcm(Cipher.ENCRYPT_MODE, Arrays.copyOf(derived, 32), NONCE, messageKey,
                Ntag424.join(content, signature));
        byte[] body = Ntag424.join(messageKey, sealed);
        message = Ntag424.join(ByteBuffer.allocate(4).putInt(body.length).array(), body);
    }

    /** Part n of the message; empty after the end. */
    public byte[] chunk(int n) {
        int start = Math.min(n * CHUNK, message.length);
        return Arrays.copyOfRange(message, start, Math.min(start + CHUNK, message.length));
    }

    /** Puts together an answer that arrives in parts. One per connection. */
    public final class Answer {
        private final ByteArrayOutputStream received = new ByteArrayOutputStream();
        private int next;

        /** Returns the decrypted answer once the last part is in, and null before that. */
        public byte[] add(byte[] part) throws GeneralSecurityException {
            if (part.length < 5) {
                throw new GeneralSecurityException("answer part is too short");
            }
            ByteBuffer header = ByteBuffer.wrap(part);
            int number = header.getShort() & 0xFFFF, count = header.getShort() & 0xFFFF;
            if (number != next || number >= count || received.size() > 16 * 1024) {
                throw new GeneralSecurityException("answer part is out of order");
            }
            received.write(part, 4, part.length - 4);
            next++;
            if (next < count) {
                return null;
            }
            byte[] sealed = received.toByteArray();
            if (sealed.length < NONCE.length + 16) {
                throw new GeneralSecurityException("answer is too short");
            }
            byte[] plain = gcm(Cipher.DECRYPT_MODE, answerKey, Arrays.copyOf(sealed, NONCE.length), null,
                    Arrays.copyOfRange(sealed, NONCE.length, sealed.length));
            if (plain.length == 0) {
                throw new GeneralSecurityException("answer is empty");
            }
            return plain;
        }
    }

    /** Reason if the whole message was refused, or 0 for any other answer. */
    public static int refusal(byte[] answer) {
        return answer.length == 2 && answer[0] == REFUSAL ? answer[1] & 0xFF : 0;
    }

    /**
     * Reason if this part is a refusal without encryption, or 0. The Master sends that when it can't read our
     * message. Anyone nearby could send it too, so show it, but don't act on it.
     */
    public static int plainRefusal(byte[] part) {
        return part.length == 5 && part[0] == -1 && part[1] == -1 && part[2] == 0 && part[3] == 0
                ? part[4] & 0xFF : 0;
    }

    // --- joining ---

    public static byte[] joinRequest(byte[] invite, byte[] phoneKey) {
        return Ntag424.join(new byte[]{JOIN}, invite, phoneKey);
    }

    /** What a phone gets when it joins. */
    public static final class Joined {
        public final byte[] grant, tokenFileKey;

        Joined(byte[] grant, byte[] tokenFileKey) {
            this.grant = grant;
            this.tokenFileKey = tokenFileKey;
        }
    }

    /** Returns null if the Master refused the invite. */
    public static Joined readJoined(byte[] answer, byte[] phoneKey, int role) throws GeneralSecurityException {
        if (answer.length < 2 || answer[0] != JOIN) {
            throw new GeneralSecurityException("this is not an answer to a request to join");
        }
        if (answer[1] != JOINED) {
            return null;
        }
        if (answer.length != 2 + GRANT_SIZE + 16) {
            throw new GeneralSecurityException("the answer has the wrong length");
        }
        byte[] grant = Arrays.copyOfRange(answer, 2, 2 + GRANT_SIZE);
        if (grant[2] != role
                || !Arrays.equals(Arrays.copyOfRange(grant, 7, GRANT_FIELDS), phoneKey)) {
            throw new GeneralSecurityException("the grant is not for this phone");
        }
        return new Joined(grant, Arrays.copyOfRange(answer, 2 + GRANT_SIZE, answer.length));
    }

    // --- handing in ---

    public static byte[] handIn(byte[] grant, List<byte[]> tokens) {
        if (grant.length != GRANT_SIZE || tokens.isEmpty() || tokens.size() > MAX_TOKENS) {
            throw new IllegalArgumentException("nothing to hand in, or too much");
        }
        ByteBuffer content = ByteBuffer.allocate(3 + GRANT_SIZE + tokens.size() * Capture.TOKEN_SIZE);
        content.put((byte) HAND_IN).put(grant).putShort((short) tokens.size());
        for (byte[] token : tokens) {
            content.put(token, 0, Capture.TOKEN_SIZE);
        }
        return content.array();
    }

    /** Result per token number. The answer must list exactly the tokens that were sent. */
    public static Map<String, Integer> readReceipt(byte[] answer, List<byte[]> tokens)
            throws GeneralSecurityException {
        ByteBuffer plain = ByteBuffer.wrap(answer);
        if (plain.remaining() != 3 + 6 * tokens.size() || plain.get() != HAND_IN
                || (plain.getShort() & 0xFFFF) != tokens.size()) {
            throw new GeneralSecurityException("receipt does not match this hand-in");
        }
        Map<String, Integer> results = new LinkedHashMap<>();
        for (byte[] token : tokens) {
            String serial = (plain.get() & 0xFF) + "-" + (plain.getInt() & 0xFFFFFFFFL);
            int status = plain.get();
            if (!serial.equals(Capture.serial(token)) || status < COUNTED || status > REFUSED) {
                throw new GeneralSecurityException("receipt does not match this hand-in");
            }
            results.put(serial, status);
        }
        return results;
    }

    // --- crypto helpers ---

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static KeyPair newKeys() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static byte[] gcm(int mode, byte[] key, byte[] nonce, byte[] extra, byte[] data)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        if (extra != null) {
            cipher.updateAAD(extra);
        }
        return cipher.doFinal(data);
    }

    /** HKDF-SHA256 (RFC 5869) without salt, 64 bytes. */
    private static byte[] hkdf(byte[] secret, byte[] info) throws GeneralSecurityException {
        byte[] key = hmac(new byte[32], secret);
        byte[] first = hmac(key, Ntag424.join(info, new byte[]{1}));
        return Ntag424.join(first, hmac(key, Ntag424.join(first, info, new byte[]{2})));
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    public static byte[] encode(ECPublicKey key) {
        return Ntag424.join(new byte[]{4}, fixed(key.getW().getAffineX()), fixed(key.getW().getAffineY()));
    }

    /** Java makes signatures in DER form; our messages use r and s of 32 bytes each. */
    public static byte[] rawSignature(byte[] der) {
        int rLength = der[3], sStart = 4 + rLength + 2;
        return Ntag424.join(fixed(new BigInteger(1, Arrays.copyOfRange(der, 4, 4 + rLength))),
                fixed(new BigInteger(1, Arrays.copyOfRange(der, sStart, sStart + der[sStart - 1]))));
    }

    private static byte[] fixed(BigInteger number) {
        byte[] raw = number.toByteArray(), out = new byte[32];
        int n = Math.min(raw.length, 32);
        System.arraycopy(raw, raw.length - n, out, 32 - n, n);
        return out;
    }
}
