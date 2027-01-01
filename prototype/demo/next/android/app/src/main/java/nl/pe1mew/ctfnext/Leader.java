package nl.pe1mew.ctfnext;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What the phone of a team leader keeps, in a GameFile: the Game Master's answer, the key for what hunters hand in, the tokens that they
 * handed in, the cards that were added and the number of tokens made. Same rules as Leader in rules.py. TeamCards changes the cards.
 *
 * Not yet: a leader who hunts too.
 */
public final class Leader {
    private static final String FIRST = "ctf-leader 2", LEFT = "ctf-left-leader 2", LAST = "end";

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

    /** What kind of team this is; 0 if the leader didn't say. */
    static final int HUNTED = 1, HUNTERS = 2;

    private static final class State {
        String joined, masterKey, messageKey, messagePublic;
        int issued, kind;
        /** The Game Master knows the kind. */
        boolean kindTold;
        /** N1: another phone leads this team now. */
        boolean replaced;
        /** How many of the tokens, from the first one, the Game Master has answered. */
        int handedIn;
        /** Of the last message that this phone sent to the Game Master in this game. */
        long sequence;
        /** Token, and the public key of the phone that brought it first (H7). */
        final Map<String, String> tokens = new LinkedHashMap<>();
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
            copy.sequence = sequence;
            copy.kind = kind;
            copy.kindTold = kindTold;
            copy.replaced = replaced;
            copy.handedIn = handedIn;
            copy.tokens.putAll(tokens);
            copy.cards.addAll(cards);
            copy.adding.putAll(adding);
            copy.loading.putAll(loading);
            copy.receipts.putAll(receipts);
            return copy;
        }

        String text() {
            StringBuilder text = new StringBuilder(FIRST + "\njoined " + joined + "\nmaster " + masterKey + "\nmessage " + messageKey + " "
                    + messagePublic + "\n" + (kind == 0 ? "" : "kind " + kind + (kindTold ? " 1\n" : " 0\n")) + (replaced ? "replaced\n" : "") + counted());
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
            StringBuilder text = new StringBuilder("issued " + issued + "\nsequence " + sequence + "\n" + (handedIn == 0 ? "" : "handedin " + handedIn + "\n"));
            for (Map.Entry<String, String> token : tokens.entrySet()) {
                text.append("token ").append(token.getKey()).append(' ').append(token.getValue()).append('\n');
            }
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
            boolean counted = false, numbered = false;
            for (String line : Arrays.asList(lines).subList(1, lines.length - 1)) {
                String[] part = line.split(" ");
                switch (part[0]) {
                    case "joined": joined = part[1]; break;
                    case "master": masterKey = part[1]; break;
                    case "message": messageKey = part[1]; messagePublic = part[2]; break;
                    case "issued": issued = Integer.parseInt(part[1]); counted = issued >= 0; break;
                    case "sequence": sequence = Long.parseLong(part[1]); numbered = sequence >= 0; break;
                    case "kind": kind = Integer.parseInt(part[1]); kindTold = part[2].equals("1"); break;
                    case "replaced": replaced = true; break;
                    case "handedin": handedIn = Integer.parseInt(part[1]); break;
                    case "token": tokens.put(part[1], part[2]); break;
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
            if (handedIn < 0 || handedIn > tokens.size() || kind < 0 || kind > HUNTERS) {
                throw new IllegalArgumentException("a number is not possible");
            }
            if (!counted || !numbered) {  // guessing 0 would give out numbers twice (T1)
                throw new IllegalArgumentException("the number of tokens or messages is missing");
            }
        }
    }

    private interface Change {
        void apply(State state);
    }

    private final GameFile file;
    public final Joined joined;
    private final byte[] masterKey, messageKey, messagePublic;
    private State state;

    /**
     * Store the Game Master's answer, with a new key for what the hunters hand in, in one step. There must be no file yet.
     *
     * folder: where leave() keeps what a phone needs when it joins again as the same leader. It then goes on counting: starting
     * again from 0 would give out numbers twice (T1).
     */
    public static Leader join(File file, Joined joined, byte[] masterKey, File folder) throws GeneralSecurityException {
        return join(file, joined, masterKey, folder, 0);
    }

    /** kind: what the leader said that the team is. Saved together with the rest, so that it can't get lost. */
    static Leader join(File file, Joined joined, byte[] masterKey, File folder, int kind) throws GeneralSecurityException {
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
        state.kind = kind;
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
        messageKey = Ntag424.hex(state.messageKey);
        messagePublic = Ntag424.hex(state.messagePublic);
        if (joined == null || !Keys.belongTogether(messageKey, messagePublic)) {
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

    /** J7, T8: end this game on this phone. All keys go. What was counted, the tokens and the receipts stay in the folder. */
    public synchronized void leave(File folder) {
        file.leave(new File(folder, keptName(joined, masterKey)), LEFT + "\n" + state.counted() + LAST + "\n");
    }

    /**
     * J7: leave a saved game that open() can't read, so all its keys go. Nobody knows how many tokens it made. So if it still shows
     * which leader this was, join() refuses that one from now on (T1), and the Game Master must replace the leader. Every line with a
     * token of a hunter stays (T8). now: in seconds.
     */
    public static void leaveDamaged(File file, File folder, long now) {
        Set<String> tokens = new LinkedHashSet<>();
        String joined = null, masterKey = null;
        for (String line : lines(file, tokens)) {
            joined = line.startsWith("joined ") ? line.substring(7) : joined;
            masterKey = line.startsWith("master ") ? line.substring(7) : masterKey;
        }
        File kept = null;
        try {
            kept = new File(folder, keptName(Joined.read(Ntag424.hex(joined)), Ntag424.hex(masterKey)));
        } catch (GeneralSecurityException | Codes.CodeException | RuntimeException e) {  // not even that is left
            kept = tokens.isEmpty() ? null : new File(folder, "leader-left-" + now + "-unknown-" + System.nanoTime() + ".txt");
        }
        if (kept != null && kept.exists()) {  // from before this phone joined again. If it can't be read, leaving must fail (T1, T8)
            lines(kept, tokens);
        }
        new GameFile(file).leave(kept, kept == null ? null : LEFT + "\nunknown\n" + String.join("", tokens) + LAST + "\n");
    }

    private static String[] lines(File file, Set<String> tokens) {
        try {
            String[] lines = new GameFile(file).read().split("\n");
            for (String line : lines) {
                if (line.matches("token [0-9a-f]+ [0-9a-f]+")) {
                    tokens.add(line + "\n");
                }
            }
            return lines;
        } catch (IOException e) {
            throw new GameFile.StorageException("the saved game can't be read at all", e);
        }
    }

    // --- tokens of hunters

    /** What became of a message, with the answer for the phone that sent it. */
    public static final class Received {
        private final byte[] answer;
        /** 0, or why the whole message was refused: one of those in Message. */
        public final int reason;
        /** For the log. Null if nothing went wrong. */
        public final Exception problem;
        final int[] statuses;

        private Received(byte[] answer, int reason, Exception problem, int[] statuses) {
            this.answer = answer;
            this.reason = reason;
            this.problem = problem;
            this.statuses = statuses;
        }

        /** size: the most that the connection can send at once. */
        public List<byte[]> parts(int size) {
            return answer == null ? Parts.unreadable() : Parts.cut(answer, size);
        }
    }

    /**
     * Act on a whole message, after which the answer can be sent: what it says is saved by then (H2). Never throws because of what a
     * phone sent. Several phones can hand in at once.
     */
    public Received receive(byte[] data) {
        Incoming message;
        try {
            message = new Incoming(messageKey, messagePublic, data);
        } catch (GeneralSecurityException | RuntimeException e) {
            return new Received(null, Message.NOT_READABLE, e, new int[0]);
        }
        try {
            int reason;
            Exception problem;
            try {
                List<byte[]> tokens = new ArrayList<>();
                byte[] phone = check(message, tokens);
                int[] statuses = add(tokens, phone);
                return new Received(message.seal(HandIn.results(Message.HAND_IN, tokens, statuses)), 0, null, statuses);
            } catch (Message.Refusal e) {
                reason = e.reason;
                problem = e;
            } catch (GeneralSecurityException | RuntimeException e) {  // also a full disk: the phone must hear that nothing was accepted
                reason = Message.RECEIVER_PROBLEM;
                problem = e;
            }
            return new Received(message.seal(new byte[]{Message.REFUSAL, (byte) reason}), reason, problem, new int[0]);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);  // it could decrypt, so it can encrypt
        }
    }

    /** H3. Fills in the tokens, which are not checked yet, and returns the key of the phone. */
    private byte[] check(Incoming message, List<byte[]> tokens) throws GeneralSecurityException, Message.Refusal {
        int phoneAt = 6 + Codes.PASS, tokensAt = phoneAt + 65 + 2;
        byte[] content = message.content;
        if (content.length < tokensAt || content[0] != Message.HAND_IN || content[1] != 0 && content[1] != 1) {
            throw new Message.Refusal(Message.NOT_UNDERSTOOD);
        }
        int count = ByteBuffer.wrap(content).getShort(tokensAt - 2) & 0xFFFF;
        if (count > HandIn.MAX_TOKENS || content.length != tokensAt + count * Token.SIZE) {
            throw new Message.Refusal(Message.NOT_UNDERSTOOD);
        }
        byte[] phone = Arrays.copyOfRange(content, phoneAt, tokensAt - 2);
        if (!message.signedBy(phone)) {
            throw new Message.Refusal(Message.NOT_SIGNED);
        }
        if (!Codes.isPassOf(joined, Arrays.copyOfRange(content, 6, phoneAt))) {
            throw new Message.Refusal(Message.NOT_ALLOWED);
        }
        for (int at = tokensAt; at < content.length; at += Token.SIZE) {
            tokens.add(Arrays.copyOfRange(content, at, at + Token.SIZE));
        }
        return phone;
    }

    /**
     * Tokens of a hunter. Returns a status for each. A leader can't check the mark of a token (T11), so a false one must not take the
     * place of the real one with the same number: here two tokens are the same only if all their bytes are (T13).
     */
    int[] add(List<byte[]> tokens, byte[] phone) throws GeneralSecurityException {
        Map<Integer, byte[]> others = new TreeMap<>(joined.teamKeys);
        others.remove(joined.team);
        int[] statuses = new int[tokens.size()];
        for (int i = 0; i < statuses.length; i++) {  // this takes long, so other phones needn't wait for it
            Token token = Token.read(tokens.get(i), others);
            boolean good = token != null && (joined.limit == 0 || token.counter <= joined.limit);  // T12
            statuses[i] = good ? HandIn.ACCEPTED : HandIn.REFUSED;
        }
        synchronized (this) {
            change(state -> {
                for (int i = 0; i < statuses.length; i++) {
                    if (statuses[i] != HandIn.REFUSED) {
                        String first = state.tokens.putIfAbsent(Ntag424.hex(tokens.get(i)), Ntag424.hex(phone));
                        statuses[i] = first == null || first.equals(Ntag424.hex(phone)) ? HandIn.ACCEPTED : HandIn.ALREADY_ACCEPTED;
                    }
                }
            });
        }
        return statuses;
    }

    /** Tokens received. Those with the same number count once: at most one of them is real. */
    public synchronized int score() {
        Set<String> numbers = new HashSet<>();
        for (String token : state.tokens.keySet()) {
            numbers.add(token.substring(2, 12));
        }
        return numbers.size();
    }

    // --- to the Game Master

    /** Everything, each time: that is always safe (H5). phone: the key with which this leader joined. */
    public synchronized HandIn handIn(Keys.Identity phone) {
        List<byte[]> tokens = new ArrayList<>();
        for (String token : state.tokens.keySet()) {
            tokens.add(Ntag424.hex(token));
        }
        return new HandIn(new HandIn.From() {
            private int answered;

            @Override
            public byte[] start(boolean more) {
                return ByteBuffer.allocate(8).put((byte) Message.LEADER_HAND_IN).put((byte) (more ? 1 : 0)).putInt(nextSequence())
                        .put((byte) joined.team).put((byte) joined.leader).array();
            }

            @Override
            public boolean handedIn(List<byte[]> tokens) {
                answered += tokens.size();
                wereHandedIn(answered);
                return true;
            }
        }, masterKey, phone, tokens);
    }

    /** All tokens are handed in in the order in which they came, so a number says which. */
    private synchronized void wereHandedIn(int first) {
        change(state -> state.handedIn = Math.max(state.handedIn, first));
    }

    /** Tokens of which the Game Master hasn't told what it did with them. */
    public synchronized int toHandIn() {
        return Math.max(0, state.tokens.size() - state.handedIn);
    }

    /** 0, HUNTED or HUNTERS. */
    synchronized int kind() {
        return state.kind;
    }

    synchronized boolean kindTold() {
        return state.kindTold;
    }

    /** The Game Master must hear it, also if it is the same as before: tokens can have come in between (H6). */
    synchronized void setKind(int kind) {
        change(state -> {
            state.kindTold = false;
            state.kind = kind;
        });
    }

    /** D4: the kind is fixed from the start of the game, but a leader who joins later can still choose it once. */
    synchronized boolean kindIsFixed(long now) {
        return state.kind != 0 && now >= joined.start;
    }

    /** The choice of the leader. False if it is too late for another kind; the same one can always be told again (H6). */
    synchronized boolean chooseKind(int kind, long now) {
        if (kindIsFixed(now) && kind != state.kind) {
            return false;
        }
        setKind(kind);
        return true;
    }

    synchronized void kindWasTold(int kind) {
        change(state -> state.kindTold = state.kind == kind);
    }

    /** N1. This phone may still show what it has, but no code, and it loads nothing more. */
    synchronized boolean replaced() {
        return state.replaced;
    }

    synchronized void setReplaced() {
        change(state -> state.replaced = true);
    }

    /** D4: tells the Game Master what kind of team this is. The answer must be right according to isKindStored(). */
    public Message teamKind(boolean hunted, Keys.Identity phone) throws GeneralSecurityException {
        return new Message(masterKey, ByteBuffer.allocate(8).put((byte) Message.TEAM_KIND).putInt(nextSequence()).put((byte) joined.team)
                .put((byte) joined.leader).put((byte) (hunted ? 1 : 2)).array(), phone);
    }

    public static boolean isKindStored(byte[] plainAnswer) {
        return Arrays.equals(plainAnswer, new byte[]{Message.TEAM_KIND, 1});
    }

    /** Saved before it is used. */
    private synchronized int nextSequence() {
        change(state -> state.sequence++);
        return (int) state.sequence;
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
