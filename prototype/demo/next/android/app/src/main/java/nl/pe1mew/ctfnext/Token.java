package nl.pe1mew.ctfnext;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Arrays;
import java.util.Map;

/** A token that was checked, version 3; see CONTRACT.md, section 2. Only the Game Master can check the mark. */
public final class Token {
    static final int SIZE = 89, RECEIPT_SIZE = 90, VERSION = 3;
    private static final int SIGNED = 25;

    public final int team, leader, counter;
    public final long issued;
    final byte[] uid;

    private Token(byte[] data) {
        ByteBuffer fields = ByteBuffer.wrap(data);
        team = data[1] & 0xFF;
        leader = data[2] & 0xFF;
        counter = fields.getInt(2) & 0xFFFFFF;
        issued = fields.getInt(6) & 0xFFFFFFFFL;
        uid = Arrays.copyOfRange(data, 10, 17);
    }

    /** Null if it is not valid, or not of one of these teams. */
    static Token read(byte[] data, Map<Integer, byte[]> teamKeys) throws GeneralSecurityException {
        if (data.length != SIZE || data[0] != VERSION || !teamKeys.containsKey(data[1] & 0xFF)) {
            return null;
        }
        Token token = new Token(data);
        if (token.counter == 0) {
            return null;
        }
        Signature check = Signature.getInstance("SHA256withECDSA");
        check.initVerify(Codes.publicKey(teamKeys.get(token.team)));
        check.update(data, 0, SIGNED);
        try {
            return check.verify(derSignature(data)) ? token : null;
        } catch (SignatureException e) {
            return null;  // not even the form of a signature
        }
    }

    /** Whether a flag's receipt names this token: same team, number and card. Nobody but the Game Master can check a receipt. */
    static boolean isReceiptFor(byte[] record, byte[] token) {
        return record.length == RECEIPT_SIZE
                && Arrays.equals(Arrays.copyOfRange(record, 10, 15), Arrays.copyOfRange(token, 1, 6))
                && Arrays.equals(Arrays.copyOfRange(record, 19, 26), Arrays.copyOfRange(token, 10, 17));
    }

    /** Java wants the two halves of the signature in DER form. */
    private static byte[] derSignature(byte[] token) {
        byte[] r = new BigInteger(1, Arrays.copyOfRange(token, SIGNED, SIGNED + 32)).toByteArray();
        byte[] s = new BigInteger(1, Arrays.copyOfRange(token, SIGNED + 32, SIZE)).toByteArray();
        return Ntag424.join(new byte[]{0x30, (byte) (4 + r.length + s.length), 2, (byte) r.length}, r,
                new byte[]{2, (byte) s.length}, s);
    }
}
