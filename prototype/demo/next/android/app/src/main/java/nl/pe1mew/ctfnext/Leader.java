package nl.pe1mew.ctfnext;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the phone of a team leader keeps, in a GameFile: the Game Master's answer, the key for what hunters hand in, the cards that
 * were added and the number of tokens made. Same rules as Leader in rules.py. TeamCards changes the cards.
 *
 * Not yet: receiving tokens of hunters, handing in, and a leader who hunts too.
 */
public final class Leader {
    private static final String FIRST = "ctf-leader 1", LEFT = "ctf-left-leader 1", LAST = "end";

    /** A card that is being added, and what it was before (F7). */
    static final class Adding {
        final int team;
        final long at;
        final byte[] message;

        Adding(int team, long at, byte[] message) {
            this.team = team;
            this.at = at;
            this.message = message;
        }
    }

    private static final class State {
        String joined, masterKey, messageKey, messagePublic;
        int issued;
        final Set<String> cards = new LinkedHashSet<>();
        final Map<String, Adding> adding = new LinkedHashMap<>();
        /** UID of a card and the token that is being written to it (T6). */
        final Map<String, String> loading = new LinkedHashMap<>();
        /** Receipts of flags that were on a card, and when they were found (R2). */
        final Map<String, Long> receipts = new LinkedHashMap<>();

        State copy() {
            State copy = new State();
            copy.joined = joined;
            copy.masterKey = masterKey;
            copy.messageKey = messageKey;
            copy.messagePublic = messagePublic;
            copy.issued = issued;
            copy.cards.addAll(cards);
            copy.adding.putAll(adding);
            copy.loading.putAll(loading);
            copy.receipts.putAll(receipts);
            return copy;
        }

        String text() {
            StringBuilder text = new StringBuilder(FIRST + "\njoined " + joined + "\nmaster " + masterKey + "\nmessage " + messageKey + " "
                    + messagePublic + "\n" + counted());
            for (String uid : cards) {
                text.append("card ").append(uid).append('\n');
            }
            for (Map.Entry<String, Adding> each : adding.entrySet()) {
                Adding card = each.getValue();
                text.append("adding ").append(each.getKey()).append(' ').append(card.team).append(' ').append(card.at).append(' ')
                        .append(card.message.length == 0 ? "-" : Ntag424.hex(card.message)).append('\n');
            }
            for (Map.Entry<String, String> each : loading.entrySet()) {
                text.append("loading ").append(each.getKey()).append(' ').append(each.getValue()).append('\n');
            }
            return text + LAST + "\n";
        }

        /** What must outlive the game on this phone. */
        String counted() {
            StringBuilder text = new StringBuilder("issued " + issued + "\n");
            for (Map.Entry<String, Long> receipt : receipts.entrySet()) {
                text.append("receipt ").append(receipt.getKey()).append(' ').append(receipt.getValue()).append('\n');
            }
            return text.toString();
        }

        void read(String text, String first) {
            String[] lines = text.split("\n");
            if (lines.length < 3 || !text.endsWith("\n" + LAST + "\n") || !lines[0].equals(first)) {
                throw new IllegalArgumentException("not a complete file");
            }
            boolean counted = false;
            for (String line : Arrays.asList(lines).subList(1, lines.length - 1)) {
                String[] part = line.split(" ");
                switch (part[0]) {
                    case "joined": joined = part[1]; break;
                    case "master": masterKey = part[1]; break;
                    case "message": messageKey = part[1]; messagePublic = part[2]; break;
                    case "issued": issued = Integer.parseInt(part[1]); counted = issued >= 0; break;
                    case "card": cards.add(part[1]); break;
                    case "adding":
                        adding.put(part[1], new Adding(Integer.parseInt(part[2]), Long.parseLong(part[3]),
                                part[4].equals("-") ? new byte[0] : Ntag424.hex(part[4])));
                        break;
                    case "loading": loading.put(part[1], part[2]); break;
                    case "receipt": receipts.put(part[1], Long.parseLong(part[2])); break;
                    default: throw new IllegalArgumentException("unknown line");
                }
            }
            if (!counted) {  // guessing 0 would give out numbers twice (T1)
                throw new IllegalArgumentException("the number of tokens is missing");
            }
        }
    }

    private interface Change {
        void apply(State state);
    }

    private final GameFile file;
    public final Joined joined;
    private final byte[] masterKey, messagePublic;
    private State state;

    /**
     * Store the Game Master's answer, with a new key for what the hunters hand in, in one step. There must be no file yet.
     *
     * folder: where leave() keeps what a phone needs when it joins again as the same leader. It then goes on counting: starting
     * again from 0 would give out numbers twice (T1).
     */
    public static Leader join(File file, Joined joined, byte[] masterKey, File folder) throws GeneralSecurityException {
        State state = new State();
        File kept = new File(folder, keptName(joined, masterKey));
        if (kept.exists()) {
            try {
                state.read(new GameFile(kept).read(), LEFT);
            } catch (IOException | RuntimeException e) {
                throw new GameFile.StorageException("what this phone kept of this game can't be read", e);
            }
        }
        KeyPair pair = Keys.newPair();
        state.joined = Ntag424.hex(joined.bytes);
        state.masterKey = Ntag424.hex(masterKey);
        state.messageKey = Ntag424.hex(Keys.bytes(pair.getPrivate()));
        state.messagePublic = Ntag424.hex(Keys.bytes(pair.getPublic()));
        new GameFile(file).replace(null, state.text(), () -> { });
        return open(file);
    }

    /** Go on after the app was closed. A file that can't be read is never replaced. */
    public static Leader open(File path) {
        GameFile file = new GameFile(path);
        try {
            State state = new State();
            state.read(file.read(), FIRST);
            return new Leader(file, state);
        } catch (IOException | GeneralSecurityException | Codes.CodeException | RuntimeException e) {
            throw new GameFile.StorageException("the saved game can't be read", e);
        }
    }

    private Leader(GameFile file, State state) throws Codes.CodeException, GeneralSecurityException {
        this.file = file;
        this.state = state;
        joined = Joined.read(Ntag424.hex(state.joined));
        masterKey = Ntag424.hex(state.masterKey);
        messagePublic = Ntag424.hex(state.messagePublic);
        if (joined == null || !Keys.belongTogether(Ntag424.hex(state.messageKey), messagePublic)) {
            throw new IllegalArgumentException("the keys are not complete");
        }
    }

    private static String keptName(Joined joined, byte[] masterKey) {
        return "leader-left-" + joined.end + "-" + Ntag424.hex(Codes.gameId(masterKey)) + "-" + joined.team + "-" + joined.leader + ".txt";
    }

    public String gameId() {
        return Ntag424.hex(Codes.gameId(masterKey));
    }

    /**
     * J4: the text for the QR code, with error correction level L. Make a new one every 30 seconds, and only while the leader asks for
     * it. role: Codes.HUNTER or Codes.RECEIVER. now: in seconds.
     */
    public String playerCode(int role, long now) throws GeneralSecurityException {
        return Codes.forPlayers(joined, masterKey, role, now, role == Codes.RECEIVER ? masterKey : messagePublic);
    }

    /** J7: end this game on this phone. All keys go; the number of tokens made and the receipts stay in the folder. */
    public synchronized void leave(File folder) {
        file.leave(new File(folder, keptName(joined, masterKey)), LEFT + "\n" + state.counted() + LAST + "\n");
    }

    /**
     * J7: leave a saved game that open() can't read, so all its keys go. Nobody knows how many tokens it made. So if it still shows
     * which leader this was, join() refuses that one from now on (T1), and the Game Master must replace the leader.
     */
    public static void leaveDamaged(File file, File folder) {
        File kept = null;
        try {
            String joined = null, masterKey = null;
            for (String line : new GameFile(file).read().split("\n")) {
                joined = line.startsWith("joined ") ? line.substring(7) : joined;
                masterKey = line.startsWith("master ") ? line.substring(7) : masterKey;
            }
            kept = new File(folder, keptName(Joined.read(Ntag424.hex(joined)), Ntag424.hex(masterKey)));
        } catch (IOException | GeneralSecurityException | Codes.CodeException | RuntimeException e) {
            // Not even that is left.
        }
        new GameFile(file).leave(kept, kept == null ? null : LEFT + "\nunknown\n" + LAST + "\n");
    }

    /** Cards that were added, also those that an earlier leader added and this one loaded. */
    public synchronized int cards() {
        return state.cards.size();
    }

    /** Tokens made, also one that is still waiting for its card to come back. */
    public synchronized int issued() {
        return state.issued;
    }

    /** How many more tokens may be made, or -1 without a limit. */
    public synchronized int left() {
        return joined.limit == 0 ? -1 : Math.max(0, joined.limit - state.issued);
    }

    /** UIDs of cards that must come back, because adding or loading broke off. */
    public synchronized List<String> unfinished() {
        Set<String> all = new LinkedHashSet<>(state.adding.keySet());
        all.addAll(state.loading.keySet());
        return new ArrayList<>(all);
    }

    // --- for TeamCards

    /** Null if this card is not being added. */
    synchronized Adding adding(String uid) {
        return state.adding.get(uid);
    }

    synchronized void setAdding(String uid, Adding card) {
        change(state -> state.adding.put(uid, card));
    }

    /** Returns false if the card had been counted before (C14). */
    synchronized boolean added(String uid) {
        boolean isNew = !state.cards.contains(uid);
        change(state -> count(state, uid));
        return isNew;
    }

    private static void count(State state, String uid) {
        state.cards.add(uid);
        state.adding.remove(uid);
    }

    /** Null if no token is being written to this card. */
    synchronized byte[] loading(String uid) {
        String token = state.loading.get(uid);
        return token == null ? null : Ntag424.hex(token);
    }

    /** Its number is stored before the card changes, so it is never used twice (T6). */
    synchronized byte[] newToken(byte[] uid, long now) throws GeneralSecurityException, Taker.Refused {
        if (left() == 0) {
            throw new Taker.Refused(Taker.Reason.LIMIT);
        }
        int counter = state.issued + 1;
        byte[] token = Token.make(joined, counter, now, uid);
        change(state -> {
            state.issued = counter;
            state.loading.put(Ntag424.hex(uid), Ntag424.hex(token));
        });
        return token;
    }

    /** Also counts the card: an earlier leader of this team may have added it (C15). */
    synchronized void loaded(String uid) {
        change(state -> {
            state.loading.remove(uid);
            count(state, uid);
        });
    }

    synchronized void keepReceipt(byte[] receipt, long now) {
        change(state -> state.receipts.put(Ntag424.hex(receipt), now));
    }

    private void change(Change change) {
        State draft = state.copy();
        change.apply(draft);
        String before = state.text(), text = draft.text();
        if (!text.equals(before)) {
            file.replace(before, text, () -> state = draft);
        }
    }
}
