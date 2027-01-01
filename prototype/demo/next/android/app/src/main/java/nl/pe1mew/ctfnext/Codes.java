package nl.pe1mew.ctfnext;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Reads join codes, and makes those that a leader shows. Same formats as codes.py; see PROTOCOL.md, section 1. Changes nothing. */
public final class Codes {
    public static final int LEADER = 1, HUNTER = 2, RECEIVER = 3;  // kinds of code
    public static final int MAX_TEAMS = 7;
    private static final int VERSION = 7, MIN_TEAMS = 2, ANIMALS = 12, CLOCK_DIFFERENCE = 120, LINK_ROOM = 36;
    private static final int LEADER_SIZE = 60, PLAYER_SIZE = 85;
    static final int SMALL_POINT = 33, FILE_KEY = 16, PASS = 23;
    private static final int SECRET = 16;
    private static final String BASE45 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";

    /** Why a code is refused. The app has another message for each. */
    public enum Reason { NOT_A_CODE, OTHER_VERSION, DAMAGED, WRONG_TIME }

    public static final class CodeException extends Exception {
        public final Reason reason;

        CodeException(Reason reason, String message) {
            super(message);
            this.reason = reason;
        }
    }

    /** What scanning another code means for a player who is in a game already (J8). */
    public enum Meaning { SAME, NEW_LEADER, OLD_LEADER, OTHER }

    /** The code of a leader for the players, or, with only the first fields, that of the Game Master for a leader. */
    public static final class Code {
        public final int kind, team;
        public final long made;
        final byte[] bytes, game;
        // Only for a leader:
        byte[] invite, masterKey;
        /** Leader.HUNTED or Leader.HUNTERS: what the Game Master chose, or an earlier leader told. 0 if the leader decides. */
        public int teamKind;
        // Only for a player:
        public int leader, teams;
        public long start, end;
        public String link = "";
        byte[] fileKey, handInKey;
        /** Shows whoever gets the tokens that this phone scanned the code (J3). */
        byte[] pass;
        byte[] animals;
        /** Public keys of the teams whose tokens this player takes. */
        Map<Integer, byte[]> teamKeys = Collections.emptyMap();

        private Code(byte[] bytes, int kind, byte[] game, long made, int team) {
            this.bytes = bytes;
            this.kind = kind;
            this.game = game;
            this.made = made;
            this.team = team;
        }

        public String gameId() {
            return Ntag424.hex(game);
        }
    }

    private Codes() {
    }

    /** now: in seconds. */
    public static Code read(String text, long now) throws CodeException {
        int colon = text.indexOf(':');
        if (colon < 4 || !text.startsWith("CTF")) {
            throw new CodeException(Reason.NOT_A_CODE, "this is not a code of the game");
        }
        String version = text.substring(3, colon);
        for (int i = 0; i < version.length(); i++) {
            if (version.charAt(i) < '0' || version.charAt(i) > '9') {
                throw new CodeException(Reason.NOT_A_CODE, "this is not a code of the game");
            }
        }
        if (!version.equals(String.valueOf(VERSION))) {
            throw new CodeException(Reason.OTHER_VERSION, "this code is of another version of the app");
        }
        Code code = parse(fromBase45(text.substring(colon + 1)));
        if (!isFresh(code, now)) {
            throw new CodeException(Reason.WRONG_TIME, "the code is too old, or a clock is wrong");
        }
        return code;
    }

    /** J5. Also to be asked when a player took long to answer a question about the code. */
    static boolean isFresh(Code code, long now) {
        return Math.abs(now - code.made) <= CLOCK_DIFFERENCE;
    }

    /** Without looking at the time: also for the code that a player saved. */
    static Code parse(byte[] data) throws CodeException {
        int kind = data.length == 0 ? 0 : data[0];
        if (kind != LEADER && kind != HUNTER && kind != RECEIVER) {
            throw new CodeException(Reason.OTHER_VERSION, "this kind of code is unknown");
        }
        return kind == LEADER ? leader(data) : player(data);
    }

    private static Code leader(byte[] data) throws CodeException {
        need(data.length == LEADER_SIZE, "the code has the wrong length");
        ByteBuffer fields = ByteBuffer.wrap(data, 1, data.length - 1);
        byte[] game = take(fields, 4);
        Code code = new Code(data, LEADER, game, unsigned(fields), fields.get() & 0xFF);
        code.invite = take(fields, 16);
        code.masterKey = fullPoint(take(fields, SMALL_POINT));
        need(Arrays.equals(gameId(code.masterKey), game), "the game does not belong to the key");
        code.teamKind = fields.get() & 0xFF;
        need(code.team >= 1 && code.team <= MAX_TEAMS, "the team is not valid");
        need(code.teamKind <= 2, "the kind of team is not valid");
        return code;
    }

    private static Code player(byte[] data) throws CodeException {
        need(data.length >= PLAYER_SIZE, "the code is not complete");
        ByteBuffer fields = ByteBuffer.wrap(data, 1, data.length - 1);
        byte[] game = take(fields, 4);
        Code code = new Code(data, data[0], game, unsigned(fields), fields.get() & 0xFF);
        code.leader = fields.get() & 0xFF;
        code.start = unsigned(fields);
        code.end = unsigned(fields);
        byte[] secret = take(fields, SECRET);
        code.pass = Ntag424.join(new byte[]{data[0], data[9], data[10]}, Arrays.copyOfRange(data, 5, 9), secret);
        code.fileKey = take(fields, FILE_KEY);
        byte[] handInKey = take(fields, SMALL_POINT);
        code.teams = fields.get() & 0xFF;
        checkTeams(code.team, code.teams);
        int keys = code.kind == RECEIVER ? 1 : code.teams - 1;
        need(fields.remaining() > code.teams + keys * SMALL_POINT, "the code is not complete");
        code.animals = take(fields, code.teams);
        code.teamKeys = new TreeMap<>();
        for (int team = 1; team <= code.teams; team++) {
            if ((team == code.team) == (code.kind == RECEIVER)) {
                code.teamKeys.put(team, fullPoint(take(fields, SMALL_POINT)));
            }
        }
        code.link = link(take(fields, fields.remaining()));
        code.handInKey = fullPoint(handInKey);
        checkAnimals(code.animals);
        checkPeriod(code.start, code.end);
        need(code.kind != RECEIVER || Arrays.equals(gameId(code.handInKey), game), "the game does not belong to the key");
        return code;
    }

    public static Meaning compare(Code current, Code scanned) {
        if (!Arrays.equals(current.game, scanned.game) || current.team != scanned.team || current.kind != scanned.kind) {
            return Meaning.OTHER;
        }
        if (scanned.leader < current.leader) {
            return Meaning.OLD_LEADER;
        }
        return scanned.leader == current.leader && Arrays.equals(scanned.handInKey, current.handInKey)
                ? Meaning.SAME : Meaning.NEW_LEADER;
    }

    // --- the pass

    private static byte[] secret(byte[] joinKey, byte[] pass) throws GeneralSecurityException {
        return Arrays.copyOf(Keys.hmac(joinKey, Message.ascii("ctf-pass-1"), Arrays.copyOf(pass, PASS - SECRET)), SECRET);
    }

    /** H3: whether a hunter got this pass from this very leader. */
    static boolean isPassOf(Joined joined, byte[] pass) throws GeneralSecurityException {
        return pass[0] == HUNTER && (pass[1] & 0xFF) == joined.team && (pass[2] & 0xFF) == joined.leader
                && MessageDigest.isEqual(secret(joined.joinKey, pass), Arrays.copyOfRange(pass, PASS - SECRET, PASS));
    }

    // --- the code that a leader shows

    /** role: HUNTER or RECEIVER. made: now, in seconds. handInKey: the public key of whoever gets this player's tokens. */
    static String forPlayers(Joined joined, byte[] masterKey, int role, long made, byte[] handInKey) throws GeneralSecurityException {
        byte[] pass = ByteBuffer.allocate(7).put((byte) role).put((byte) joined.team).put((byte) joined.leader).putInt((int) made).array();
        byte[] secret = secret(joined.joinKey, pass);
        ByteArrayOutputStream keys = new ByteArrayOutputStream();
        for (Map.Entry<Integer, byte[]> key : joined.teamKeys.entrySet()) {
            if ((key.getKey() == joined.team) == (role == RECEIVER)) {
                keys.write(Keys.small(key.getValue()), 0, SMALL_POINT);
            }
        }
        ByteBuffer fields = ByteBuffer.allocate(PLAYER_SIZE);
        fields.put((byte) role).put(gameId(masterKey)).put(pass, 3, 4).put((byte) joined.team).put((byte) joined.leader)
                .putInt((int) joined.start).putInt((int) joined.end).put(secret).put(joined.fileKey).put(Keys.small(handInKey))
                .put((byte) joined.animals.length);
        return "CTF" + VERSION + ":" + toBase45(Ntag424.join(fields.array(), joined.animals, keys.toByteArray(), joined.link));
    }

    // --- parts that codes and the answer to a leader share

    static void checkTeams(int team, int teams) throws CodeException {
        need(teams >= MIN_TEAMS && teams <= MAX_TEAMS && team >= 1 && team <= teams, "the team or the number of teams is not valid");
    }

    static void checkAnimals(byte[] animals) throws CodeException {
        Set<Byte> different = new HashSet<>();
        for (byte animal : animals) {
            need(animal >= 1 && animal <= ANIMALS && different.add(animal), "the animals are not valid");
        }
    }

    static void checkPeriod(long start, long end) throws CodeException {
        need(start < end, "the game ends before it starts");
    }

    static void need(boolean right, String message) throws CodeException {
        if (!right) {
            throw new CodeException(Reason.DAMAGED, message);
        }
    }

    static byte[] take(ByteBuffer from, int size) {
        byte[] part = new byte[size];
        from.get(part);
        return part;
    }

    static long unsigned(ByteBuffer from) {
        return from.getInt() & 0xFFFFFFFFL;
    }

    static byte[] gameId(byte[] masterKey) {
        try {
            return Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(masterKey), 4);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);  // every phone has SHA-256
        }
    }

    /** The web address on the cards, with the rules of found.py: printable, short, and with the right first part. */
    static String link(byte[] data) throws CodeException {
        need(data.length == 1 + (data[0] & 0xFF), "the web address has the wrong length");
        if (data.length == 1) {
            return "";
        }
        need(data[1] == 2 || data[1] == 4, "the web address is not valid");
        for (int i = 2; i < data.length; i++) {
            need(data[i] >= 33 && data[i] <= 126, "the web address is not valid");
        }
        String rest = new String(data, 2, data.length - 2, StandardCharsets.US_ASCII);
        boolean www = data[1] == 2;
        need(rest.length() <= LINK_ROOM && (www || !rest.regionMatches(true, 0, "www.", 0, 4)), "the web address is not valid");
        String host = ((www ? "www." : "") + rest).split("/", 2)[0].replaceAll("^\\.+|\\.+$", "");
        need(host.contains("."), "the web address is not valid");
        return (www ? "https://www." : "https://") + rest;
    }

    private static String toBase45(byte[] data) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < data.length; i += 2) {
            boolean two = i + 1 < data.length;
            int number = two ? (data[i] & 0xFF) << 8 | data[i + 1] & 0xFF : data[i] & 0xFF;
            for (int digits = two ? 3 : 2; digits > 0; digits--) {
                text.append(BASE45.charAt(number % 45));
                number /= 45;
            }
        }
        return text.toString();
    }

    private static byte[] fromBase45(String text) throws CodeException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < text.length(); i += 3) {
            int size = Math.min(3, text.length() - i), number = 0;
            for (int k = size - 1; k >= 0; k--) {
                int digit = BASE45.indexOf(text.charAt(i + k));
                need(digit >= 0, "the code has a wrong character");
                number = 45 * number + digit;
            }
            need(size > 1 && number < (size == 3 ? 0x10000 : 0x100), "the code has a wrong character");
            if (size == 3) {
                out.write(number >> 8);
            }
            out.write(number);
        }
        return out.toByteArray();
    }

    // --- keys on the curve P-256 ---

    static final BigInteger P =
            new BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16);
    private static final BigInteger B =
            new BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16);

    static BigInteger ySquare(BigInteger x) {
        return x.pow(3).subtract(x.multiply(BigInteger.valueOf(3))).add(B).mod(P);
    }

    /** From 33 to 65 bytes. Android can't read the short form itself. */
    static byte[] fullPoint(byte[] small) throws CodeException {
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(small, 1, SMALL_POINT));
        need((small[0] == 2 || small[0] == 3) && x.compareTo(P) < 0, "a key is not valid");
        BigInteger square = ySquare(x);
        BigInteger y = square.modPow(P.add(BigInteger.ONE).shiftRight(2), P);
        need(y.multiply(y).mod(P).equals(square), "a key is not valid");
        if (y.testBit(0) != (small[0] == 3)) {
            y = P.subtract(y);
        }
        byte[] full = new byte[65];
        full[0] = 4;
        System.arraycopy(small, 1, full, 1, 32);
        System.arraycopy(Keys.fixed(y.toByteArray()), 0, full, 33, 32);
        return full;
    }
}
