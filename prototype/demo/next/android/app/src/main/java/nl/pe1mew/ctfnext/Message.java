package nl.pe1mew.ctfnext;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The sender's side of one encrypted, signed message and its answer; see PROTOCOL.md, section 3. Incoming is the other side. Not how it
 * travels: that will be Bluetooth, in Parts.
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

    /** Kinds of message: the first byte of the content, and of the answer. */
    static final int JOIN = 4, HAND_IN = 5, LEADER_HAND_IN = 6, TEAM_KIND = 7;
    /** Why a receiver refuses the whole message. */
    public static final int NOT_UNDERSTOOD = 1, NOT_SIGNED = 2, NOT_ALLOWED = 3, NOT_READABLE = 4, RECEIVER_PROBLEM = 5;
    static final int REFUSAL = 0, NONCE_SIZE = 12;

    /** Encrypted and signed, but not yet cut in parts. */
    public final byte[] bytes;
    final byte[] content;
    private final byte[] answerKey;

    Message(byte[] receiver, byte[] content, Keys.Identity phone) throws GeneralSecurityException {
        this(receiver, content, phone, Keys.newPair());
    }

    /** Only tests choose the message key themselves: a key encrypts one message. */
    Message(byte[] receiver, byte[] content, Keys.Identity phone, KeyPair pair) throws GeneralSecurityException {
        byte[] messagePublic = Keys.bytes(pair.getPublic());
        byte[][] keys = keys(pair.getPrivate(), receiver, messagePublic, receiver);
        byte[] signature = phone.sign(signedText(messagePublic, receiver, content));
        this.content = content;
        answerKey = keys[1];
        bytes = Ntag424.join(messagePublic,
                gcm(Cipher.ENCRYPT_MODE, keys[0], new byte[NONCE_SIZE], messagePublic, Ntag424.join(content, signature)));
    }

    /** Two keys: one for the message, one for the answer. HKDF-SHA256 (RFC 5869) without salt, 64 bytes. */
    static byte[][] keys(PrivateKey own, byte[] other, byte[] messagePublic, byte[] receiver) throws GeneralSecurityException {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(own);
        agreement.doPhase(Keys.publicKey(other), true);
        byte[] key = Keys.hmac(new byte[32], agreement.generateSecret()), info = Ntag424.join(ascii("ctf-keys-3"), messagePublic, receiver);
        byte[] first = Keys.hmac(key, info, new byte[]{1});
        return new byte[][]{first, Keys.hmac(key, first, info, new byte[]{2})};
    }

    /** It covers the message key and the receiver, so the signature can't be used in another message. */
    static byte[] signedText(byte[] messagePublic, byte[] receiver, byte[] content) {
        return Ntag424.join(ascii("ctf-message-3"), messagePublic, receiver, content);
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

    static byte[] gcm(int mode, byte[] key, byte[] nonce, byte[] extra, byte[] data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(extra);
        return cipher.doFinal(data);
    }

    static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
