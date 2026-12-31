package nl.pe1mew.ctfnext;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the phone of a hunter or receiver keeps, in a GameFile: the code that it scanned, and the tokens that it took.
 */
public final class Player {
    private static final String FIRST = "ctf-player 2", LEFT = "ctf-left 2", LAST = "end";

    /** This code can't be used here now. */
    public static final class NotAllowed extends Exception {
        public final Codes.Meaning meaning;

        NotAllowed(Codes.Meaning meaning) {
            super("not allowed: " + meaning);
            this.meaning = meaning;
        }
    }

    private static final class State {
        String code;
        /** Of the last message that this phone made in this game. */
        long sequence = -1;
        /** Token, and whether it was handed in. */
        final Map<String, Boolean> tokens = new LinkedHashMap<>();
        /** UID of a card and the token that is being taken off it (C7). */
        final Map<String, String> taking = new LinkedHashMap<>();

        State copy() {
            State copy = new State();
            copy.code = code;
            copy.sequence = sequence;
            copy.tokens.putAll(tokens);
            copy.taking.putAll(taking);
            return copy;
        }

        String text() {
            StringBuilder text = new StringBuilder(FIRST + "\ncode " + code + "\nsequence " + sequence + "\n");
            for (Map.Entry<String, Boolean> token : tokens.entrySet()) {
                text.append("token ").append(token.getKey()).append(token.getValue() ? " 1\n" : " 0\n");
            }
            for (Map.Entry<String, String> half : taking.entrySet()) {
                text.append("taking ").append(half.getKey()).append(' ').append(half.getValue()).append('\n');
            }
            return text + LAST + "\n";
        }

        static State read(String text) {
            State state = new State();
            String[] lines = text.split("\n");
            if (lines.length < 3 || !text.endsWith("\n" + LAST + "\n") || !lines[0].equals(FIRST)) {
                throw new IllegalArgumentException("not a complete file");
            }
            for (String line : Arrays.asList(lines).subList(1, lines.length - 1)) {
                String[] part = line.split(" ");
                switch (part[0]) {
                    case "code": state.code = part[1]; break;
                    case "sequence": state.sequence = Long.parseLong(part[1]); break;
                    case "token": state.tokens.put(part[1], part[2].equals("1")); break;
                    case "taking": state.taking.put(part[1], part[2]); break;
                    default: throw new IllegalArgumentException("unknown line");
                }
            }
            if (state.sequence < 0) {  // guessing 0 would make the Game Master take new messages for old ones
                throw new IllegalArgumentException("the number of the last message is missing");
            }
            return state;
        }
    }

    private interface Change {
        void apply(State state);
    }

    private final GameFile file;
    private State state;
    private Codes.Code code;

    /**
     * Start with this code. There must be no file yet. If the folder of the file still has something of this game that was left, the
     * numbers of the messages go on from there.
     */
    public static Player join(File file, Codes.Code code) throws NotAllowed {
        if (code.kind != Codes.HUNTER && code.kind != Codes.RECEIVER) {
            throw new NotAllowed(Codes.Meaning.OTHER);
        }
        State state = new State();
        state.code = Ntag424.hex(code.bytes);
        state.sequence = lastSequence(file.getAbsoluteFile().getParentFile(), code);
        Player player = new Player(new GameFile(file), null);
        player.save(state);
        return player;
    }

    /** If this phone can't tell what its last number was, the time of the code is certainly higher. */
    private static long lastSequence(File folder, Codes.Code code) {
        File[] files = folder.listFiles((place, name) -> name.endsWith(".txt"));
        long last = 0;
        for (File each : files == null ? new File[0] : files) {
            try {
                String[] lines = new GameFile(each).read().split("\n");
                if (lines[0].startsWith("ctf-left ") && !(lines[0].equals(LEFT) && lines[1].startsWith("game ")
                        && !lines[1].equals("game " + code.gameId()))) {
                    last = Math.max(last, lines[0].equals(LEFT) && lines[1].startsWith("game ") && lines[2].matches("sequence \\d{1,10}")
                            ? Long.parseLong(lines[2].substring(9)) : code.made);
                }
            } catch (IOException | RuntimeException e) {
                last = Math.max(last, code.made);
            }
        }
        return last;
    }

    /** Go on after the app was closed. A file that can't be read is never replaced: there may be tokens in it. */
    public static Player open(File path) {
        GameFile file = new GameFile(path);
        try {
            return new Player(file, State.read(file.read()));
        } catch (IOException | RuntimeException e) {
            throw new GameFile.StorageException("the saved game can't be read", e);
        }
    }

    private Player(GameFile file, State state) {
        this.file = file;
        this.state = state;
        if (state != null) {
            code = parsed(state);
        }
    }

    private static Codes.Code parsed(State state) {
        try {
            return Codes.parse(Ntag424.hex(state.code));
        } catch (Codes.CodeException e) {
            throw new IllegalArgumentException(e);
        }
    }

    public synchronized Codes.Code code() {
        return code;
    }

    /** J8, H5: scan a code when already in a game. Keeps all tokens. confirmed: also if this leader seems to be replaced. */
    public synchronized Codes.Meaning scan(Codes.Code scanned, boolean confirmed) throws NotAllowed {
        Codes.Meaning meaning = Codes.compare(code, scanned);
        if (meaning == Codes.Meaning.OTHER || meaning == Codes.Meaning.OLD_LEADER && !confirmed) {
            throw new NotAllowed(meaning);
        }
        boolean otherKey = !Arrays.equals(code.handInKey, scanned.handInKey);
        change(state -> {
            if (otherKey) {  // a hunter with another leader; a receiver keeps the Game Master
                state.tokens.replaceAll((token, handedIn) -> false);
            }
            state.code = Ntag424.hex(scanned.bytes);
        });
        return meaning;
    }

    /**
     * J7, T8: end this game on this phone. The tokens, also the half taken ones, stay in the file kept, but not the code: that holds
     * the key of the cards. If this fails, the player is still in the game.
     */
    public synchronized void leave(File kept) {
        StringBuilder text = new StringBuilder(LEFT + "\ngame " + code.gameId() + "\nsequence " + state.sequence + "\n");
        for (String line : state.text().split("\n")) {
            if (line.startsWith("token ") || line.startsWith("taking ")) {
                text.append(line).append('\n');
            }
        }
        file.leave(kept, text + LAST + "\n");
    }

    /** The same for a saved game that open() can't read: every line with a token stays, and the rest goes. */
    public static void leaveDamaged(File path, File kept) {
        GameFile file = new GameFile(path);
        StringBuilder text = new StringBuilder(LEFT + "\n");
        try {
            for (String line : file.read().split("\n")) {
                if (line.matches("token [0-9a-f]+ [01]|taking [0-9a-f]+ [0-9a-f]+")) {
                    text.append(line).append('\n');
                }
            }
        } catch (IOException e) {
            throw new GameFile.StorageException("the saved game can't be read at all", e);
        }
        file.leave(kept, text + LAST + "\n");
    }

    public synchronized int count() {
        return state.tokens.size();
    }

    /** UIDs of cards that must come back (G58). */
    public synchronized List<String> halfTaken() {
        return new ArrayList<>(state.taking.keySet());
    }

    public synchronized List<byte[]> toHandIn() {
        List<byte[]> tokens = new ArrayList<>();
        for (Map.Entry<String, Boolean> token : state.tokens.entrySet()) {
            if (!token.getValue()) {
                tokens.add(Ntag424.hex(token.getKey()));
            }
        }
        return tokens;
    }

    /**
     * After the answer, whatever the status. The tokens stay on the phone (T8). handInKey: of the code with which they were sent;
     * an answer from a leader who was replaced meanwhile doesn't count (H5).
     */
    synchronized boolean handedIn(List<byte[]> tokens, byte[] handInKey) {
        if (!Arrays.equals(code.handInKey, handInKey)) {
            return false;
        }
        change(state -> {
            for (byte[] token : tokens) {
                state.tokens.replace(Ntag424.hex(token), true);
            }
        });
        return true;
    }

    /** Hand in what was not handed in yet, to the leader or the Game Master. phone: this phone's own key. */
    public synchronized HandIn handIn(Keys.Identity phone) throws GeneralSecurityException {
        Codes.Code from = code;
        byte[] publicKey = phone.publicKey();
        return new HandIn(new HandIn.From() {
            @Override
            public byte[] start(boolean more) {
                Long sequence = nextSequence(from.handInKey);
                return sequence == null ? null : ByteBuffer.allocate(6 + Codes.PASS + publicKey.length).put((byte) Message.HAND_IN)
                        .put((byte) (more ? 1 : 0)).putInt(sequence.intValue()).put(from.pass).put(publicKey).array();
            }

            @Override
            public boolean handedIn(List<byte[]> tokens) {
                return Player.this.handedIn(tokens, from.handInKey);
            }
        }, from.handInKey, phone, toHandIn());
    }

    /** Saved before it is used. Null if this player hands in to someone else now. */
    private synchronized Long nextSequence(byte[] handInKey) {
        if (!Arrays.equals(code.handInKey, handInKey)) {
            return null;
        }
        change(state -> state.sequence++);
        return state.sequence;
    }

    // --- for Taker

    /** T13: all bytes, not only the number. */
    synchronized boolean has(byte[] token) {
        return state.tokens.containsKey(Ntag424.hex(token));
    }

    /** Null if no token of this card was half taken. */
    synchronized byte[] taking(String uid) {
        String token = state.taking.get(uid);
        return token == null ? null : Ntag424.hex(token);
    }

    synchronized void setTaking(String uid, byte[] token) {
        change(state -> state.taking.put(uid, Ntag424.hex(token)));
    }

    synchronized void dropTaking(String uid) {
        change(state -> state.taking.remove(uid));
    }

    /** In one step, so that the token is never in neither place. */
    synchronized void keep(String uid, byte[] token) {
        change(state -> {
            state.tokens.putIfAbsent(Ntag424.hex(token), false);
            state.taking.remove(uid);
        });
    }

    // --- the file

    private void change(Change change) {
        State draft = state.copy();
        change.apply(draft);
        if (!draft.text().equals(state.text())) {
            save(draft);
        }
    }

    private void save(State draft) {
        Codes.Code changed = parsed(draft);
        file.replace(state == null ? null : state.text(), draft.text(), () -> {
            state = draft;
            code = changed;
        });
    }
}
