package nl.pe1mew.ctftrial;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;

/** The formats of the draft PROTOCOL.md that this trial needs, with made-up contents. */
final class Formats {
    private Formats() {
    }

    // --- join code ---

    private static final String BASE45 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";
    static final int CODE_SIZE = 328, TEAMS = 7;

    /** The largest hunters' code. The token file key is replaced by a check over the bytes before it. */
    static String code(long now) {
        byte[] all = random(CODE_SIZE);
        ByteBuffer code = ByteBuffer.wrap(all);
        code.put((byte) 2).put(new byte[]{1, 2, 3, 4}).putInt((int) now).put((byte) 1).put((byte) 0)
                .putInt((int) now + 3600).putInt((int) now + 10800);
        code.position(35);
        code.put(sha256(Arrays.copyOf(all, 35)), 0, 16);
        code.position(84);
        code.put((byte) TEAMS);
        for (int team = 1; team <= TEAMS; team++) {
            code.put((byte) team);
        }
        code.position(85 + TEAMS + 33 * (TEAMS - 1));
        code.put((byte) 37).put((byte) 4);
        while (code.hasRemaining()) {
            code.put((byte) 'x');
        }
        return "CTF6:" + toBase45(all);
    }

    /** Seconds since the code was made. */
    static long age(String text, long now) {
        if (!text.startsWith("CTF6:")) {
            throw new IllegalArgumentException("not a game code");
        }
        byte[] code = fromBase45(text.substring(5));
        if (code.length != CODE_SIZE || code[0] != 2 || code[84] != TEAMS
                || !Arrays.equals(Arrays.copyOfRange(code, 35, 51), Arrays.copyOf(sha256(Arrays.copyOf(code, 35)), 16))) {
            throw new IllegalArgumentException("damaged code of " + code.length + " bytes");
        }
        return now - (ByteBuffer.wrap(code).getInt(5) & 0xFFFFFFFFL);
    }

    private static String toBase45(byte[] data) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < data.length; i += 2) {
            boolean pair = i + 1 < data.length;
            int n = pair ? (data[i] & 0xFF) << 8 | data[i + 1] & 0xFF : data[i] & 0xFF;
            for (int k = 0; k < (pair ? 3 : 2); k++, n /= 45) {
                out.append(BASE45.charAt(n % 45));
            }
        }
        return out.toString();
    }

    private static byte[] fromBase45(String text) {
        byte[] out = new byte[text.length() / 3 * 2 + (text.length() % 3 == 2 ? 1 : 0)];
        for (int i = 0, at = 0; i < text.length(); i += 3) {
            int size = Math.min(3, text.length() - i), n = 0;
            for (int k = size - 1; k >= 0; k--) {
                int digit = BASE45.indexOf(text.charAt(i + k));
                if (digit < 0) {
                    throw new IllegalArgumentException("not a game code");
                }
                n = 45 * n + digit;
            }
            if (size == 1 || n >= (size == 3 ? 65536 : 256)) {
                throw new IllegalArgumentException("not a game code");
            }
            if (size == 3) {
                out[at++] = (byte) (n >> 8);
            }
            out[at++] = (byte) n;
        }
        return out;
    }

    // --- Bluetooth ---

    /** Announcement of a leader who receives: kind 3, team 1, game 01020304, score 0. */
    static final UUID ANNOUNCED = UUID.fromString("7c9e0010-5a1d-4c3b-0301-010203040000");
    static final UUID SERVICE = UUID.fromString("7c9e0011-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID MESSAGE = UUID.fromString("7c9e0012-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID SELECT = UUID.fromString("7c9e0013-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID ANSWER = UUID.fromString("7c9e0014-5a1d-4c3b-9f27-c7fde3000001");

    static final int PART = 500, MAX_MESSAGE = 64 * 1024;
    /** As large as handing in 500 tokens, and its answer. */
    static final int HAND_IN = 44737, RECEIPT = 12 + 3 + 6 * 500 + 16;

    static int parts(byte[] data, int size) {
        return (data.length + size - 5) / (size - 4);
    }

    /** Part n: number, count, data; in total at most size bytes. */
    static byte[] part(byte[] data, int n, int size) {
        int start = n * (size - 4), length = Math.min(size - 4, data.length - start);
        return ByteBuffer.allocate(4 + length).putShort((short) n).putShort((short) parts(data, size))
                .put(data, start, length).array();
    }

    /** Puts together a message or answer that comes in parts. */
    static final class Joiner {
        private final java.io.ByteArrayOutputStream received = new java.io.ByteArrayOutputStream();
        private int next;

        /** Everything once the last part is in, and null before that. */
        byte[] add(byte[] part) {
            ByteBuffer header = ByteBuffer.wrap(part);
            if (part.length < 5) {
                throw new IllegalArgumentException("part is too short");
            }
            int n = header.getShort() & 0xFFFF, count = header.getShort() & 0xFFFF;
            if (n != next || n >= count || received.size() + part.length > MAX_MESSAGE) {
                throw new IllegalArgumentException("part " + n + " instead of " + next);
            }
            received.write(part, 4, part.length - 4);
            return ++next == count ? received.toByteArray() : null;
        }
    }

    /** In this trial the answer starts with the hash of the message, so that the sender knows that it came in whole. */
    static byte[] receipt(byte[] message) {
        byte[] answer = random(RECEIPT);
        System.arraycopy(sha256(message), 0, answer, 0, 32);
        return answer;
    }

    static boolean matches(byte[] answer, byte[] message) {
        return answer.length == RECEIPT && Arrays.equals(Arrays.copyOf(answer, 32), sha256(message));
    }

    static byte[] random(int size) {
        byte[] data = new byte[size];
        new SecureRandom().nextBytes(data);
        return data;
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte b : bytes) {
            text.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
        }
        return text.toString();
    }
}
