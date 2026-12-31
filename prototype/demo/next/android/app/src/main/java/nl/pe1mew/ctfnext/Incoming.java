package nl.pe1mew.ctfnext;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;

/** The receiver's side of a Message: decrypted, but not yet checked. See PROTOCOL.md, section 3. */
final class Incoming {
    private static final int POINT = 65;

    final byte[] content;
    private final byte[] signature, messagePublic, receiver, answerKey;

    /** A GeneralSecurityException means that this phone can't read it: damaged, or for another game or leader. */
    Incoming(byte[] privateKey, byte[] publicKey, byte[] data) throws GeneralSecurityException {
        if (data.length < POINT) {
            throw new GeneralSecurityException("this is not a message of the game");
        }
        receiver = publicKey;
        messagePublic = Arrays.copyOf(data, POINT);
        byte[][] keys = Message.keys(Keys.privateKey(privateKey), messagePublic, messagePublic, receiver);
        byte[] plain = Message.gcm(Cipher.DECRYPT_MODE, keys[0], new byte[Message.NONCE_SIZE], messagePublic,
                Arrays.copyOfRange(data, POINT, data.length));
        int size = Math.max(0, plain.length - Keys.SIGNATURE_SIZE);
        content = Arrays.copyOf(plain, size);
        signature = Arrays.copyOfRange(plain, size, plain.length);
        answerKey = keys[1];
    }

    boolean signedBy(byte[] phone) {
        try {
            return signature.length == Keys.SIGNATURE_SIZE
                    && Keys.verify(phone, signature, Message.signedText(messagePublic, receiver, content));
        } catch (GeneralSecurityException e) {
            return false;  // that isn't even a key
        }
    }

    byte[] seal(byte[] plain) throws GeneralSecurityException {
        byte[] nonce = new byte[Message.NONCE_SIZE];
        new SecureRandom().nextBytes(nonce);
        return Ntag424.join(nonce, Message.gcm(Cipher.ENCRYPT_MODE, answerKey, nonce, new byte[0], plain));
    }
}
