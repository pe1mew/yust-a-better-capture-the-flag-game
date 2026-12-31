package nl.pe1mew.ctfnext;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Cuts a message or an answer in parts for Bluetooth, and puts the parts of one together again; see PROTOCOL.md, section 3. Every
 * connection has its own.
 */
public final class Parts {
    static final int MAX_PART = 500, MAX_MESSAGE = 64 * 1024;
    private static final int HEADER = 4;
    private static final byte[] UNREADABLE = {-1, -1, 0, 0, Message.NOT_READABLE};

    /** This part doesn't fit. Only part 0 is accepted after that. */
    public static final class WrongPart extends Exception {
        /** The receiver could not read the message. Anyone can send that, so keep looking until the time is over. */
        public final boolean unreadable;

        WrongPart(String message, boolean unreadable) {
            super(message);
            this.unreadable = unreadable;
        }
    }

    private final ByteArrayOutputStream data = new ByteArrayOutputStream();
    private int next, count = -1;

    /** size: the most that the connection can write at once. */
    public static List<byte[]> cut(byte[] data, int size) {
        int room = Math.min(size, MAX_PART) - HEADER, count = (data.length + room - 1) / room;
        List<byte[]> parts = new ArrayList<>();
        for (int number = 0; number < count; number++) {
            byte[] piece = Arrays.copyOfRange(data, number * room, Math.min(data.length, (number + 1) * room));
            parts.add(ByteBuffer.allocate(HEADER + piece.length).putShort((short) number).putShort((short) count).put(piece).array());
        }
        return parts;
    }

    /** The only answer that is not encrypted. */
    static List<byte[]> unreadable() {
        return new ArrayList<>(Arrays.asList(UNREADABLE.clone()));
    }

    /** The whole message once the last part is in, and null before that. Part 0 always starts again. */
    public byte[] add(byte[] part) throws WrongPart {
        if (Arrays.equals(part, UNREADABLE)) {
            throw wrong("the receiver could not read the message", true);
        }
        if (part.length <= HEADER || part.length > MAX_PART) {
            throw wrong("a part has the wrong length", false);
        }
        ByteBuffer header = ByteBuffer.wrap(part);
        int number = header.getShort() & 0xFFFF, of = header.getShort() & 0xFFFF;
        if (number == 0) {
            data.reset();
            next = 0;
            count = of;
        }
        if (number != next || of != count || number >= of) {
            throw wrong("a part is missing or out of order", false);
        }
        data.write(part, HEADER, part.length - HEADER);
        next++;
        if (data.size() > MAX_MESSAGE) {
            throw wrong("the message is too large", false);
        }
        return next == count ? data.toByteArray() : null;
    }

    private WrongPart wrong(String message, boolean unreadable) {
        data.reset();
        next = 0;
        count = -1;
        return new WrongPart(message, unreadable);
    }
}
