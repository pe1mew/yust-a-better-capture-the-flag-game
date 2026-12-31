package nl.pe1mew.ctfnext;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Map;

/** A token that was checked, version 3; see CONTRACT.md, section 2. Only the Game Master can check the mark. */
public final class Token {
    static final int SIZE = 89, RECEIPT_SIZE = 90, VERSION = 3;
    private static final int SIGNED = 25, MARK = 8, MAX_COUNTER = 0xFFFFFF;

    public final int team, leader, counter;
    public final long issued;
    final byte[] uid;

    private Token(byte[] data) {
        ByteBuffer fields = ByteBuffer.wrap(data);
        team = data[1] & 0xFF;
        leader = data[2] & 0xFF;
        counter = fields.getInt(2) & MAX_COUNTER;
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
        return Keys.verify(teamKeys.get(token.team), Arrays.copyOfRange(data, SIGNED, SIZE), Arrays.copyOf(data, SIGNED)) ? token : null;
    }

    /** counter: from 1, and never the same twice for one leader (T1). */
    static byte[] make(Joined joined, int counter, long now, byte[] uid) throws GeneralSecurityException {
        if (counter < 1 || counter > MAX_COUNTER || uid.length != 7) {
            throw new IllegalArgumentException("no such token");
        }
        byte[] start = ByteBuffer.allocate(SIGNED - MARK).put((byte) VERSION).put((byte) joined.team)
                .putInt(joined.leader << 24 | counter).putInt((int) now).put(uid).array();
        byte[] mark = Arrays.copyOf(Keys.hmac(joined.joinKey, Message.ascii("ctf-token-3"), start), MARK);  // T10
        byte[] fields = Ntag424.join(start, mark);
        return Ntag424.join(fields, Keys.sign(Keys.privateKey(joined.teamKey), fields));
    }

    /** Whether a flag's receipt names this token: same team, number and card. Nobody but the Game Master can check a receipt. */
    static boolean isReceiptFor(byte[] record, byte[] token) {
        return record.length == RECEIPT_SIZE
                && Arrays.equals(Arrays.copyOfRange(record, 10, 15), Arrays.copyOfRange(token, 1, 6))
                && Arrays.equals(Arrays.copyOfRange(record, 19, 26), Arrays.copyOfRange(token, 10, 17));
    }
}
