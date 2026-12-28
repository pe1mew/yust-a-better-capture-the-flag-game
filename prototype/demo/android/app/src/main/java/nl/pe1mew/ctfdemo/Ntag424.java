package nl.pe1mew.ctfdemo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Login and encrypted file access for NTAG424 DNA. Same protocol as prototype/ntag424.py. */
public final class Ntag424 {
    /** The connection to the card: IsoDep on a phone, a simulated card in tests. */
    public interface Link {
        byte[] transceive(byte[] apdu) throws IOException;
    }

    /** The card answered, but refused the command or gave a wrong reply. */
    public static final class CardException extends Exception {
        public final int status;

        CardException(String message, int status) {
            super(message);
            this.status = status;
        }
    }

    private static final byte[] SELECT = hex("00A4040C07D276000085010100");
    private static final byte[] ZERO_IV = new byte[16];

    private final Link link;
    private byte[] encKey, macKey, ti;
    private int counter;

    public Ntag424(Link link) {
        this.link = link;
    }

    public void select() throws IOException, CardException {
        send(SELECT, 0x9000);
    }

    /** Needs no login. */
    public int keyVersion(int keyNo) throws IOException, CardException {
        return command(0x64, new byte[]{(byte) keyNo}, 0x9100)[0] & 0xFF;
    }

    public void login(int keyNo, byte[] key) throws IOException, CardException, GeneralSecurityException {
        byte[] b = cbc(key, ZERO_IV, command(0x71, new byte[]{(byte) keyNo, 0}, 0x91AF), false);
        byte[] a = new byte[16];
        new SecureRandom().nextBytes(a);
        byte[] answer = cbc(key, ZERO_IV, join(a, rotate(b)), true);
        byte[] plain = cbc(key, ZERO_IV, command(0xAF, answer, 0x9100), false);
        if (!Arrays.equals(Arrays.copyOfRange(plain, 4, 20), rotate(a))) {
            throw new CardException("card did not prove it knows the key", 0);
        }
        ti = Arrays.copyOf(plain, 4);
        counter = 0;
        byte[] mix = join(Arrays.copyOf(a, 2), new byte[6],
                Arrays.copyOfRange(b, 6, 16), Arrays.copyOfRange(a, 8, 16));
        for (int i = 0; i < 6; i++) {
            mix[2 + i] = (byte) (a[2 + i] ^ b[i]);
        }
        encKey = cmac(key, join(hex("A55A00010080"), mix));
        macKey = cmac(key, join(hex("5AA500010080"), mix));
    }

    public byte[] read(int fileNo, int length) throws IOException, CardException, GeneralSecurityException {
        byte[] data = secure(0xAD, header(fileNo, 0, length), null);
        if (data.length != length) {
            throw new CardException("read " + data.length + " bytes, expected " + length, 0);
        }
        return data;
    }

    public void write(int fileNo, byte[] data) throws IOException, CardException, GeneralSecurityException {
        write(fileNo, 0, data);
    }

    public void write(int fileNo, int offset, byte[] data)
            throws IOException, CardException, GeneralSecurityException {
        secure(0x8D, header(fileNo, offset, data.length), data);
    }

    /** Reads from a file that is open to everyone. Needs no login; call it before one. */
    public byte[] readPublic(int fileNo, int offset, int length) throws IOException, CardException {
        return command(0xAD, header(fileNo, offset, length), 0x9100);
    }

    private static byte[] header(int fileNo, int offset, int length) {
        return new byte[]{(byte) fileNo, (byte) offset, (byte) (offset >> 8), (byte) (offset >> 16),
                (byte) length, (byte) (length >> 8), (byte) (length >> 16)};
    }

    private byte[] secure(int cmd, byte[] header, byte[] data)
            throws IOException, CardException, GeneralSecurityException {
        byte[] body = data == null ? header
                : join(header, cbc(encKey, iv(0xA5, 0x5A), pad(data), true));
        byte[] reply = command(cmd, join(body, mac(cmd, body)), 0x9100);
        counter++;
        if (reply.length < 8) {
            throw new CardException("card reply is too short", 0);
        }
        byte[] encrypted = Arrays.copyOf(reply, reply.length - 8);
        if (!Arrays.equals(Arrays.copyOfRange(reply, reply.length - 8, reply.length), mac(0, encrypted))) {
            throw new CardException("card reply failed its integrity check", 0);
        }
        return encrypted.length == 0 ? encrypted
                : unpad(cbc(encKey, iv(0x5A, 0xA5), encrypted, false));
    }

    private byte[] iv(int first, int second) throws GeneralSecurityException {
        byte[] block = join(new byte[]{(byte) first, (byte) second}, ti, count(), new byte[8]);
        return cbc(encKey, ZERO_IV, block, true);
    }

    private byte[] count() {
        return new byte[]{(byte) counter, (byte) (counter >> 8)};
    }

    /** The card uses every second byte of the CMAC. */
    private byte[] mac(int first, byte[] body) throws GeneralSecurityException {
        byte[] full = cmac(macKey, join(new byte[]{(byte) first}, count(), ti, body));
        byte[] result = new byte[8];
        for (int i = 0; i < 8; i++) {
            result[i] = full[2 * i + 1];
        }
        return result;
    }

    private byte[] command(int cmd, byte[] data, int expected) throws IOException, CardException {
        return send(join(new byte[]{(byte) 0x90, (byte) cmd, 0, 0, (byte) data.length}, data, new byte[1]), expected);
    }

    private byte[] send(byte[] apdu, int expected) throws IOException, CardException {
        byte[] reply = link.transceive(apdu);
        if (reply == null || reply.length < 2) {
            throw new IOException("no reply from the card");
        }
        int n = reply.length - 2;
        int status = (reply[n] & 0xFF) << 8 | (reply[n + 1] & 0xFF);
        if (status != expected) {
            throw new CardException(String.format("card answered %04X", status), status);
        }
        return Arrays.copyOf(reply, n);
    }

    // --- crypto helpers ---

    static byte[] cbc(byte[] key, byte[] iv, byte[] data, boolean encrypt) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(data);
    }

    /** AES-CMAC (RFC 4493); Android has no standard implementation. */
    static byte[] cmac(byte[] key, byte[] data) throws GeneralSecurityException {
        byte[] subkey = shift(cbc(key, ZERO_IV, new byte[16], true));
        boolean whole = data.length > 0 && data.length % 16 == 0;
        byte[] padded = whole ? data.clone() : pad(data);
        if (!whole) {
            subkey = shift(subkey);
        }
        for (int i = 0; i < 16; i++) {
            padded[padded.length - 16 + i] ^= subkey[i];
        }
        byte[] out = cbc(key, ZERO_IV, padded, true);
        return Arrays.copyOfRange(out, out.length - 16, out.length);
    }

    private static byte[] shift(byte[] in) {
        byte[] out = new byte[16];
        for (int i = 0; i < 16; i++) {
            out[i] = (byte) (in[i] << 1 | (i < 15 ? (in[i + 1] & 0xFF) >> 7 : 0));
        }
        if (in[0] < 0) {
            out[15] ^= (byte) 0x87;
        }
        return out;
    }

    private static byte[] pad(byte[] data) {
        byte[] out = Arrays.copyOf(data, (data.length / 16 + 1) * 16);
        out[data.length] = (byte) 0x80;
        return out;
    }

    private static byte[] unpad(byte[] data) throws CardException {
        int n = data.length - 1;
        while (n >= 0 && data[n] == 0) {
            n--;
        }
        if (n < 0 || data[n] != (byte) 0x80) {
            throw new CardException("bad padding in card reply", 0);
        }
        return Arrays.copyOf(data, n);
    }

    private static byte[] rotate(byte[] in) {
        byte[] out = Arrays.copyOfRange(in, 1, 17);
        out[15] = in[0];
        return out;
    }

    static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    public static byte[] hex(String text) {
        if (text.length() % 2 != 0) {
            throw new IllegalArgumentException("odd number of hex digits");
        }
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    public static String hex(byte[] data) {
        StringBuilder out = new StringBuilder();
        for (byte b : data) {
            out.append(String.format("%02x", b & 0xFF));
        }
        return out.toString();
    }
}
