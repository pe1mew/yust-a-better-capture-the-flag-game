package nl.pe1mew.ctfnext;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the phone of a hunter or receiver keeps: the code that it scanned, and the tokens that it took. In one file, that is
 * replaced in one step: a change counts only once it is on the disk and was read back. If saving fails, nothing has changed.
 *
 * Only the very last step is different: if the folder can't be written to the disk, there is an error but the change stands.
 */
public final class Player {
    private static final String FIRST = "ctf-player 1", LAST = "end";

    /** The phone could not save. Not an IOException: those mean that the card must be tapped again. */
    public static final class StorageException extends RuntimeException {
        StorageException(String message, Throwable cause) {
            super(message, cause);
        }
    }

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
        /** Token, and whether it was handed in. */
        final Map<String, Boolean> tokens = new LinkedHashMap<>();
        /** UID of a card and the token that is being taken off it (C7). */
        final Map<String, String> taking = new LinkedHashMap<>();

        State copy() {
            State copy = new State();
            copy.code = code;
            copy.tokens.putAll(tokens);
            copy.taking.putAll(taking);
            return copy;
        }

        String text() {
            StringBuilder text = new StringBuilder(FIRST + "\ncode " + code + "\n");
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
                    case "token": state.tokens.put(part[1], part[2].equals("1")); break;
                    case "taking": state.taking.put(part[1], part[2]); break;
                    default: throw new IllegalArgumentException("unknown line");
                }
            }
            return state;
        }
    }

    private interface Change {
        void apply(State state);
    }

    private final File file;
    private State state;
    private Codes.Code code;

    /** Start with this code. There must be no file yet. */
    public static Player join(File file, Codes.Code code) throws NotAllowed {
        if (code.kind != Codes.HUNTER && code.kind != Codes.RECEIVER) {
            throw new NotAllowed(Codes.Meaning.OTHER);
        }
        if (file.exists()) {
            throw new StorageException("there is already a game in this file", null);
        }
        State state = new State();
        state.code = Ntag424.hex(code.bytes);
        Player player = new Player(file, null);
        player.save(state);
        return player;
    }

    /** Go on after the app was closed. A file that can't be read is never replaced: there may be tokens in it. */
    public static Player open(File file) {
        try {
            return new Player(file, State.read(onDisk(file)));
        } catch (IOException | RuntimeException e) {
            throw new StorageException("the saved game can't be read", e);
        }
    }

    private Player(File file, State state) {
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
        StringBuilder text = new StringBuilder("ctf-left 1\ngame " + code.gameId() + "\n");
        for (String line : state.text().split("\n")) {
            if (line.startsWith("token ") || line.startsWith("taking ")) {
                text.append(line).append('\n');
            }
        }
        try {
            write(kept, text + LAST + "\n");
            syncFolder();
            Files.deleteIfExists(temporary().toPath());
            Files.delete(file.toPath());
            syncFolder();
        } catch (IOException e) {
            throw new StorageException("the phone could not leave the game", e);
        }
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
    synchronized void handedIn(List<byte[]> tokens, byte[] handInKey) {
        if (Arrays.equals(code.handInKey, handInKey)) {
            change(state -> {
                for (byte[] token : tokens) {
                    state.tokens.replace(Ntag424.hex(token), true);
                }
            });
        }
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

    private static String onDisk(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private void save(State draft) {
        try {
            if (state != null && !onDisk(file).equals(state.text())) {
                throw new IOException("something else changed the file");
            }
            Codes.Code changed = parsed(draft);
            write(temporary(), draft.text());
            Files.move(temporary().toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            state = draft;
            code = changed;
            syncFolder();
        } catch (IOException e) {
            throw new StorageException("the phone could not save", e);
        }
    }

    private File temporary() {
        return new File(file.getPath() + ".tmp");
    }

    private static void write(File to, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(to)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!onDisk(to).equals(text)) {
            throw new IOException("the file could not be read back");
        }
    }

    /** Otherwise a power cut could still bring the old file back. */
    private void syncFolder() throws IOException {
        try (FileChannel folder = FileChannel.open(file.getAbsoluteFile().getParentFile().toPath(), StandardOpenOption.READ)) {
            folder.force(true);
        }
    }
}
