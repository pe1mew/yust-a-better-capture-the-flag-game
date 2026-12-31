package nl.pe1mew.ctfnext;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The sender's side of one encrypted, signed message and its answer; see PROTOCOL.md, section 3. Not how it travels: that will be
 * Bluetooth. So far only for a leader who joins.
 */
public final class Message {
    /** The receiver refused the whole message, with a reason of the protocol. The sender keeps everything it has. */
    public static final class Refusal extends Exception {
        public final int reason;

        Refusal(int reason) {
            super("the message was refused: " + reason);
            this.reason = reason;
        }
    }

    private static final int JOIN = 4, REFUSAL = 0, NOT_UNDERSTOOD = 1, NONCE_SIZE = 12;

    /** Encrypted and signed, but not yet cut in parts. */
    public final byte[] bytes;
    private final byte[] answerKey;

    Message(byte[] receiver, byte[] content, Keys.Identity phone) throws GeneralSecurityException {
        this(receiver, content, phone, Keys.newPair());
    }

    /** Only tests choose the message key themselves: a key encrypts one message. */
    Message(byte[] receiver, byte[] content, Keys.Identity phone, KeyPair pair) throws GeneralSecurityException {
        byte[] messageKey = Keys.bytes(pair.getPublic());
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(pair.getPrivate());
        agreement.doPhase(Keys.publicKey(receiver), true);
        // HKDF-SHA256 (RFC 5869) without salt, 64 bytes
        byte[] key = Keys.hmac(new byte[32], agreement.generateSecret()), info = Ntag424.join(ascii("ctf-keys-3"), messageKey, receiver);
        byte[] first = Keys.hmac(key, info, new byte[]{1});
        answerKey = Keys.hmac(key, first, info, new byte[]{2});
        byte[] signature = phone.sign(Ntag424.join(ascii("ctf-message-3"), messageKey, receiver, content));
        bytes = Ntag424.join(messageKey,
                gcm(Cipher.ENCRYPT_MODE, first, new byte[NONCE_SIZE], messageKey, Ntag424.join(content, signature)));
    }

    /** A new leader asks the Game Master to join. */
    public static Message join(Codes.Code code, Keys.Identity phone) throws GeneralSecurityException {
        return new Message(code.masterKey, Ntag424.join(new byte[]{JOIN}, code.invite, phone.publicKey()), phone);
    }

    /** The plain answer. A GeneralSecurityException means that this isn't the answer to this message: try again. */
    public byte[] openAnswer(byte[] answer) throws GeneralSecurityException, Refusal {
        if (answer.length < NONCE_SIZE) {
            throw new GeneralSecurityException("the answer is too short");
        }
        byte[] plain = gcm(Cipher.DECRYPT_MODE, answerKey, Arrays.copyOf(answer, NONCE_SIZE), new byte[0],
                Arrays.copyOfRange(answer, NONCE_SIZE, answer.length));
        if (plain.length == 0 || plain[0] == REFUSAL) {
            throw new Refusal(plain.length == 2 ? plain[1] & 0xFF : NOT_UNDERSTOOD);
        }
        return plain;
    }

    private static byte[] gcm(int mode, byte[] key, byte[] nonce, byte[] extra, byte[] data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(extra);
        return cipher.doFinal(data);
    }

    static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
