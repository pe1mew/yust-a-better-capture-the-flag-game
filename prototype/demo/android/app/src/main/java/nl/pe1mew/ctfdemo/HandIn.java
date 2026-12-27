package nl.pe1mew.ctfdemo;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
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

/** One hand-in of tokens to the Master: the encrypted message and its receipt. See PROTOCOL.md. */
public final class HandIn {
    public static final int COUNTED = 1, ALREADY_COUNTED = 2, REFUSED = 3;
    public static final int MAX_TOKENS = 500;
    static final int CHUNK = 500;
    private static final int VERSION = 1, PHONE_ID_SIZE = 8;
    private static final byte[] NONCE = new byte[12];  // safe: every key encrypts exactly one message

    private final byte[] message, receiptKey;
    private final List<byte[]> tokens;

    public HandIn(byte[] masterKey, byte[] phoneId, List<byte[]> tokens) throws GeneralSecurityException {
        this(masterKey, phoneId, tokens, newKeys());
    }

    /** Only tests choose the key pair themselves. */
    public HandIn(byte[] masterKey, byte[] phoneId, List<byte[]> tokens, KeyPair keys)
            throws GeneralSecurityException {
        if (phoneId.length != PHONE_ID_SIZE || tokens.isEmpty() || tokens.size() > MAX_TOKENS) {
            throw new IllegalArgumentException("nothing to hand in, or too much");
        }
        this.tokens = tokens;
        byte[] phoneKey = encode((ECPublicKey) keys.getPublic());
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(keys.getPrivate());
        agreement.doPhase(Capture.decodeKey(masterKey), true);
        byte[] derived = hkdf(agreement.generateSecret(),
                Ntag424.join("ctfdemo-handin-1".getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                        phoneKey, masterKey));
        receiptKey = Arrays.copyOfRange(derived, 32, 64);

        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        plain.write(VERSION);
        plain.write(phoneId, 0, phoneId.length);
        plain.write(tokens.size() >> 8);
        plain.write(tokens.size());
        for (byte[] token : tokens) {
            plain.write(token, 0, Capture.TOKEN_SIZE);
        }
        byte[] sealed = gcm(Cipher.ENCRYPT_MODE, Arrays.copyOf(derived, 32), phoneKey, plain.toByteArray());
        byte[] body = Ntag424.join(phoneKey, sealed);
        message = Ntag424.join(ByteBuffer.allocate(4).putInt(body.length).array(), body);
    }

    /** Part n of the message; empty after the end. */
    public byte[] chunk(int n) {
        int start = Math.min(n * CHUNK, message.length);
        return Arrays.copyOfRange(message, start, Math.min(start + CHUNK, message.length));
    }

    /** Puts together a receipt that arrives in parts. One per connection. */
    public final class Receipt {
        private final ByteArrayOutputStream received = new ByteArrayOutputStream();
        private int next;

        /** Returns the result per token number once the last part is in, and null before that. */
        public Map<String, Integer> add(byte[] part) throws GeneralSecurityException {
            if (part.length < 5) {
                throw new GeneralSecurityException("receipt part is too short");
            }
            ByteBuffer header = ByteBuffer.wrap(part);
            int number = header.getShort() & 0xFFFF, count = header.getShort() & 0xFFFF;
            if (number != next || number >= count || received.size() > 16 * 1024) {
                throw new GeneralSecurityException("receipt part is out of order");
            }
            received.write(part, 4, part.length - 4);
            next++;
            return next == count ? open(received.toByteArray()) : null;
        }
    }

    private Map<String, Integer> open(byte[] sealed) throws GeneralSecurityException {
        ByteBuffer plain = ByteBuffer.wrap(gcm(Cipher.DECRYPT_MODE, receiptKey, null, sealed));
        if (plain.remaining() != 3 + 6 * tokens.size() || plain.get() != VERSION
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

    private static KeyPair newKeys() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static byte[] gcm(int mode, byte[] key, byte[] extra, byte[] data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, NONCE));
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

    private static byte[] encode(ECPublicKey key) {
        return Ntag424.join(new byte[]{4}, fixed(key.getW().getAffineX()), fixed(key.getW().getAffineY()));
    }

    private static byte[] fixed(BigInteger number) {
        byte[] raw = number.toByteArray(), out = new byte[32];
        int n = Math.min(raw.length, 32);
        System.arraycopy(raw, raw.length - n, out, 32 - n, n);
        return out;
    }
}
