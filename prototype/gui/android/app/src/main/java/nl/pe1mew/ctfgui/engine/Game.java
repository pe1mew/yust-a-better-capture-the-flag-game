package nl.pe1mew.ctfgui.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The behaviour of the app, without any screen: what is allowed when, and what happens. Numbers such as G33 refer
 * to GUI-DESIGN.md.
 */
public final class Game {
    public enum Role { NONE, MASTER, LEADER, RECEIVER, HUNTER }

    public enum Kind { UNDECIDED, HUNTED, HUNTERS }

    public enum Phase { NONE, BEFORE, RUNNING, OVER }

    public enum Screen { JOIN, CHECK, GAME, CARDS, TEAMS, RESULT, TEAM, HAND_OUT, RECEIVE, HUNT }

    /** What the Game Master's Cards screen does with a card. */
    public enum CardMode { PREPARE, RESTORE }

    /** What the Game Master knows of a team. */
    public static final class Team {
        public int animal;
        public boolean joined;
        /** UNDECIDED: the Game Master doesn't know it yet. */
        public Kind kind = Kind.UNDECIDED;
        /** What the Game Master chose when making the game. UNDECIDED: the leader decides (G81). */
        public Kind set = Kind.UNDECIDED;
        /** A leader's phone told the kind, and not only the Game Master chose it. */
        public boolean told;
        public int tokens;
        /** Phones of this team that handed in something, and how many of them have finished (G75). */
        public int phones, finished;
        /** The Game Master doesn't wait for the other phones. */
        public boolean closed;
        /** Number of the leader; one more after each replacement. */
        public int leader = 1;

        /** Also a team whose leader was replaced: its receivers and tokens still count. */
        public boolean plays() {
            return joined || leader > 1;
        }

        public boolean handedIn() {
            return closed || (phones > 0 && finished >= phones);
        }

        /** The leader, or what the team handed in, says something else than the Game Master chose (G83). */
        public boolean changed() {
            return set != Kind.UNDECIDED && kind != set;
        }

        /** There is a leader, but only the Game Master's choice is known (G83). */
        public boolean notConfirmed() {
            return joined && !told && phones == 0 && kind != Kind.UNDECIDED;
        }

        /** A phone started handing in and hasn't finished. */
        public boolean halfway() {
            return phones > finished && !closed;
        }
    }

    /** What stays on the phone after leaving a game, so that it can be handed in again (G74). */
    public static final class Kept {
        public Role role = Role.NONE;
        Kind kind = Kind.UNDECIDED;
        public int team, animal;
        String game = "";
        public int leader;
        int open, handedIn;
        /** For a leader, who goes on counting after joining again. */
        int handedOut, limit, myCards;
        boolean started;
        long start;
        public long end;

        public int tokens() {
            return open + handedIn;
        }

        long until() {
            return end + DAY;
        }
    }

    /** What the player has to answer after scanning a code: during a game (G71), or to join as a leader (G82). */
    public enum Question { NONE, OLD_LEADER, OTHER_GAME, KIND }

    public static final class Event {
        public final long at;
        public final Message message;

        Event(long at, Message message) {
            this.at = at;
            this.message = message;
        }
    }

    public static final class Rank {
        public final int place, team, tokens;

        Rank(int place, int team, int tokens) {
            this.place = place;
            this.team = team;
            this.tokens = tokens;
        }
    }

    public interface Listener {
        void changed();

        void message(Message message);

        /** The scanned code needs an answer: see {@link #question}. */
        void ask(Question question);

        /** The game starts in 3, 2 or 1 seconds (G92). */
        void second(int left);

        /** The game starts now (G93). True if the screen shows that; otherwise a message says it. */
        boolean started();
    }

    public static final int MAX_TEAMS = 7, ANIMALS = 12;
    private static final long MINUTE = 60_000, LEAVE_AFTER = 5 * MINUTE, DAY = 24 * 60 * MINUTE;

    // State that is saved.
    public Role role = Role.NONE;
    public int team;
    public Kind kind = Kind.UNDECIDED;
    public long startAt, endAt;
    public int animal;
    public int held, handedIn, received, handedOut, limit, myCards;
    public boolean started, delayed, alsoHunts, sendScore = true, handedInAll;
    public boolean configured, newKey = true;
    /** The Game Master leads a team as well. */
    public boolean leading;
    public int teamCount = 5, prepared, restored;
    public final Team[] teams = new Team[MAX_TEAMS + 1];
    /** The web address for whoever finds a card. Kept for the next game (G62). */
    public String link = "";
    /** The address that came with the join code. Forgotten when the game is left. */
    private String joinedLink = "";
    /** The game and the leader of the code that was scanned. */
    private String gameId = "";
    public int leader;
    /** The Game Master knows which kind of team this is. */
    public boolean told;
    /** Another phone leads this team now: no codes any more. */
    public boolean replaced;
    /** Cards that were prepared and not restored yet. They belong to the key, so they are kept for the next game (G77). */
    public int cardsOut;
    /** The last game, also as another role or in another team of that game. */
    private final List<Kept> kept = new ArrayList<>();
    /** The Game Master's own team: whether this phone was counted, and with how many tokens. */
    private boolean ownPhone;
    private int ownTokens;
    /** The teams of the last tokens that were captured, and that hunters handed in, as digits: for the movements (G85). */
    private String captured = "", collected = "";

    // State of this moment.
    private Screen screen = Screen.JOIN;
    public boolean busy, addingCards;
    /** While busy: the phone's own window is about to come, or open (G79). */
    public boolean asking;
    /** While busy: the phones are connected (G87). */
    public boolean linked;
    private int exchange;
    /** How often in a row the leader didn't answer (G72). */
    private int noAnswers;
    public Question question = Question.NONE;
    private Ports.Code asked;
    public boolean masterReceiving;
    public CardMode cardMode = CardMode.PREPARE;
    public boolean nfc = true, bluetooth = true;
    public int battery = 80;
    public boolean gameNearby;
    public final List<Integer> teamsNearby = new ArrayList<>();
    public Ports.What checked;
    public int checkedTeam;
    /** Hunting mode: the app is open but looks switched off (G55). */
    private boolean dimmed;
    /** The card that was only half taken, or null. */
    private String half;
    private String halfDisc = "";
    /** The user tapped the message about that card away, so it isn't shown again (G18). */
    private boolean halfSeen;
    /** The card with a real token, or used for something else, that the Game Master wants to clear, or null (G60, G76). */
    private String clearing;
    /** It was used for something else. */
    public boolean overwriting;
    public int clearingTeam;
    public boolean clearingSure;
    public Message message;
    public boolean unseen;
    public final List<Event> events = new ArrayList<>();

    private final Ports.Clock clock;
    private final Ports.Contact contact;
    private final Ports.Store store;
    private Listener listener;
    private long lastTick;

    public Game(Ports.Clock clock, Ports.Contact contact, Ports.Store store) {
        this.clock = clock;
        this.contact = contact;
        this.store = store;
        clearTeams();
        lastTick = clock.now();
        load();
    }

    public void listen(Listener listener) {
        this.listener = listener;
    }

    private void clearTeams() {
        for (int i = 0; i <= MAX_TEAMS; i++) {
            teams[i] = new Team();
            teams[i].animal = Math.max(0, i - 1);
        }
    }

    // --- time ---

    public long now() {
        return clock.now();
    }

    public Phase phase() {
        if (role == Role.NONE || (role == Role.MASTER && !configured)) {
            return Phase.NONE;
        }
        return now() < startAt ? Phase.BEFORE : now() < endAt ? Phase.RUNNING : Phase.OVER;
    }

    /** Time to show in the strip: until the start, or until the end. */
    public long timeLeft() {
        return Math.max(0, (phase() == Phase.BEFORE ? startAt : endAt) - now());
    }

    /** The screen counts down to the start. Not any more for a leader who started early (G91, G93). */
    public boolean countsDown() {
        return phase() == Phase.BEFORE && !started && !replaced;
    }

    /** 10 to 1 in the last seconds before the start, and otherwise 0 (G92). */
    public int lastSeconds() {
        long seconds = (timeLeft() + 999) / 1000;
        return countsDown() && seconds <= 10 ? (int) seconds : 0;
    }

    /** May tokens be loaded now? A leader can start by hand, earlier or later than planned. */
    public boolean handingOut() {
        return started && !replaced && phase() != Phase.OVER;
    }

    /** Call about every second. */
    public void tick() {
        long now = now(), before = lastTick;
        lastTick = now;
        if (role == Role.NONE && kept.removeIf(last -> now >= last.until())) {
            changed();
        }
        if (role == Role.NONE || (role == Role.MASTER && !configured) || now <= before) {
            return;
        }
        long second = countsDown() ? (startAt - now + 999) / 1000 : 0;
        if (second > 0 && second <= 3 && (startAt - before + 999) / 1000 != second && listener != null) {
            listener.second((int) second);
        }
        if (before < endAt && now >= endAt) {
            addingCards = false;
            fixScreen();
            say(Message.Kind.SUCCESS, Message.Key.OVER, 0, 0);
        } else if (before < endAt - MINUTE && now >= endAt - MINUTE) {
            say(Message.Kind.WARNING, Message.Key.ONE_MINUTE, 0, 0);
        } else if (endAt - 10 * MINUTE > startAt && before < endAt - 10 * MINUTE && now >= endAt - 10 * MINUTE) {  // not in a game of 10 minutes
            say(Message.Kind.WARNING, Message.Key.TEN_MINUTES, 0, 0);
        } else if (before < startAt && now >= startAt) {
            fixScreen();
            boolean onTime = now - startAt < 2000 && listener != null;  // and not when the app is opened later
            if (leads() && kind == Kind.HUNTED && !started && !replaced) {
                screen = Screen.HAND_OUT;
                if (message != null && message.key == Message.Key.NOT_STARTED) {
                    message = null;  // not true any more, and it covers Start
                }
                if (onTime) {
                    listener.started();
                }
                changed();
            } else if (onTime && !busy && !started && !askHalf() && (screen == Screen.HUNT || screen == Screen.GAME
                    || (screen == Screen.RECEIVE && role == Role.RECEIVER)) && listener.started()) {
                message = null;
                note(new Message(Message.Kind.SUCCESS, Message.Key.STARTED, 0, 0, Message.Move.NONE, ""));
                changed();
            } else {
                say(Message.Kind.SUCCESS, Message.Key.STARTED, 0, 0);
            }
        }
        if (role != Role.MASTER && now >= endAt + LEAVE_AFTER && finished()) {
            leave();
        }
    }

    /** Nothing is left to do, so the phone may leave by itself. "No tokens" has to be handed in too (H6 in the contract). */
    private boolean finished() {
        boolean toMaster = role == Role.RECEIVER || (role == Role.LEADER && kind == Kind.HUNTERS && !replaced);
        return !busy && question == Question.NONE && toDo() == 0 && (!toMaster || handedInAll);
    }

    /** True for a team leader, also if that is the Game Master. */
    public boolean leads() {
        return role == Role.LEADER || (role == Role.MASTER && leading);
    }

    // --- screens ---

    public Screen screen() {
        return screen;
    }

    /** The tabs that are allowed now (section 7 of the design). */
    public List<Screen> tabs() {
        Phase phase = phase();
        if (replaced) {
            return Arrays.asList(Screen.TEAM, Screen.CHECK);
        }
        switch (role) {
            case MASTER:
            case LEADER: {
                List<Screen> tabs = new ArrayList<>();
                if (role == Role.MASTER) {
                    tabs.addAll(Arrays.asList(Screen.GAME, Screen.CARDS, Screen.TEAMS));
                    if (phase == Phase.OVER) {
                        tabs.add(Screen.RESULT);
                    }
                    if (!leading) {
                        tabs.add(Screen.CHECK);
                        return tabs;
                    }
                }
                if (kind == Kind.HUNTED) {
                    tabs.add(Screen.HAND_OUT);  // also before the start, because a leader may start early
                } else if (kind == Kind.HUNTERS && phase != Phase.BEFORE) {
                    tabs.add(Screen.RECEIVE);
                }
                if (alsoHunts && kind == Kind.HUNTERS) {
                    tabs.add(Screen.HUNT);
                }
                tabs.add(Screen.TEAM);
                tabs.add(Screen.CHECK);
                return tabs;
            }
            case RECEIVER:
                return Arrays.asList(Screen.RECEIVE, Screen.CHECK);
            case HUNTER:
                return Arrays.asList(Screen.HUNT, Screen.CHECK);
            default:
                return Arrays.asList(Screen.JOIN, Screen.CHECK);
        }
    }

    private void fixScreen() {
        if (!tabs().contains(screen)) {
            screen = tabs().get(0);
        }
    }

    /** False if changing is locked (G28) or that tab isn't there. */
    public boolean show(Screen wanted) {
        if (busy || !tabs().contains(wanted)) {
            return false;
        }
        if (wanted != screen) {
            addingCards = false;
            cardMode = CardMode.PREPARE;  // restoring is always a deliberate choice
            clearing = null;
            if (wanted == Screen.CHECK) {
                checked = null;
            }
        }
        screen = wanted;
        changed();
        return true;
    }

    /** The neighbouring tab, or null at the end of the row. */
    public Screen neighbour(int offset) {
        List<Screen> tabs = tabs();
        int index = tabs.indexOf(screen) + offset;
        return index < 0 || index >= tabs.size() ? null : tabs.get(index);
    }

    // --- hunting mode ---

    /** Only on a screen that changes a card, and only while it does so (G55). */
    public boolean canDim() {
        return !busy && (screen == Screen.HAND_OUT ? handingOut()
                : phase() == Phase.RUNNING && (screen == Screen.HUNT || (screen == Screen.RECEIVE && role == Role.RECEIVER)));
    }

    public boolean dimmed() {
        return dimmed;
    }

    public void setDimmed(boolean on) {
        boolean before = dimmed;
        dimmed = on && canDim();
        if (dimmed) {
            message = null;
        } else if (before && askHalf()) {
            message = halfMessage();
        }
        changed();
    }

    /** A card was only half taken and has not come back yet. */
    public boolean halfOpen() {
        return half != null;
    }

    // --- cards ---

    /** A card is held against the phone (G33 to G38). */
    public void present(Ports.Card card) {
        if (busy) {
            return;
        }
        if (!nfc) {
            warn(Message.Key.NFC_OFF);
            return;
        }
        Ports.What what = card.look();
        if (what == Ports.What.REUSED && screen != Screen.CARDS) {
            what = Ports.What.NOT_GAME;  // only the Game Master has to know
        }
        if (what == Ports.What.MOVED) {
            warn(Message.Key.MOVED);
            return;
        }
        if (screen == Screen.HUNT) {
            take(card, what, false);
        } else if (screen == Screen.RECEIVE && role == Role.RECEIVER) {
            take(card, what, true);
        } else if (screen == Screen.HAND_OUT) {
            loadToken(card, what);
        } else if (screen == Screen.CARDS) {
            prepare(card, what);
        } else if (screen == Screen.TEAM && addingCards) {
            addCard(card, what);
        } else {
            // Before joining, a phone knows only the public status of a card, and that can't tell a copy.
            checked = what == Ports.What.COPY && role == Role.NONE ? Ports.What.TOKEN : what;
            checkedTeam = checked == Ports.What.TOKEN || checked == Ports.What.EMPTY ? card.team() : 0;
            message = null;
            screen = Screen.CHECK;
            changed();
        }
    }

    private boolean playing() {
        if (phase() == Phase.RUNNING) {
            return true;
        }
        warn(phase() == Phase.OVER ? Message.Key.OVER : Message.Key.NOT_STARTED);
        return false;
    }

    /** False, with a message, if it is a card that nobody can play with. */
    private boolean playable(Ports.What what) {
        if (what == Ports.What.NOT_GAME) {
            warn(Message.Key.NOT_GAME_CARD);
        } else if (what == Ports.What.OTHER_GAME) {
            warn(Message.Key.OTHER_GAME);
        } else if (what == Ports.What.COPY) {
            say(Message.Kind.ERROR, Message.Key.COPIED, 0, 0);
        } else {
            return true;
        }
        return false;
    }

    private void take(Ports.Card card, Ports.What what, boolean ownTeam) {
        if (!playing() || !playable(what)) {
            return;
        }
        if (ownTeam != (card.team() == team)) {
            warn(ownTeam ? Message.Key.OTHER_TEAM : Message.Key.OWN_TEAM);
        } else if (what == Ports.What.EMPTY) {
            warn(Message.Key.CARD_EMPTY);
        } else if (done(card, what, card.take())) {
            if (ownTeam) {
                received++;
                handedInAll = false;
                score();
                say(Message.Kind.SUCCESS, Message.Key.DELIVERED, 0, 0, Message.Move.CARD_IN, "" + team);
            } else {
                held++;
                captured = last(captured + card.team());
                say(Message.Kind.SUCCESS, Message.Key.CAPTURED, card.team(), 0, Message.Move.CARD_IN, "" + card.team());
            }
        }
    }

    private void loadToken(Ports.Card card, Ports.What what) {
        if (!handingOut()) {
            warn(phase() == Phase.OVER ? Message.Key.OVER : Message.Key.NOT_STARTED);
        } else if (!playable(what)) {
            return;
        } else if (card.team() != team) {
            warn(Message.Key.OTHER_TEAM);
        } else if (what == Ports.What.TOKEN) {
            warn(Message.Key.ALREADY_LOADED);
        } else if (limit > 0 && handedOut >= limit) {
            warn(Message.Key.NONE_LEFT);
        } else if (done(card, what, card.load())) {
            handedOut++;
            say(Message.Kind.SUCCESS, Message.Key.LOADED, 0, 0, Message.Move.CARD_OUT, "" + team);
        }
    }

    private void prepare(Ports.Card card, Ports.What what) {
        if (what == Ports.What.OTHER_GAME) {
            warn(Message.Key.OTHER_GAME);
        } else if (what == Ports.What.REUSED && !sure(card)) {
            askToClear(card, true);
        } else if (cardMode == CardMode.RESTORE) {
            boolean playing = phase() == Phase.RUNNING;
            if (what == Ports.What.NOT_GAME) {
                warn(Message.Key.NOT_GAME_CARD);
            } else if (playing && what == Ports.What.TOKEN && !sure(card)) {
                askToClear(card, false);
            } else if (done(card, what, card.restore())) {
                restored++;
                cardsOut = Math.max(0, cardsOut - 1);
                clearing = null;
                if (playing) {
                    cardMode = CardMode.PREPARE;  // one card at a time, so that no other card is cleared by mistake
                }
                boolean copy = what == Ports.What.COPY;
                say(Message.Kind.SUCCESS, copy ? Message.Key.COPY_CLEARED : Message.Key.CARD_RESTORED, 0, restored);
            }
        } else if (what == Ports.What.COPY) {
            warn(Message.Key.COPY_RESTORE_FIRST);
        } else if (done(card, what, card.prepare(link))) {
            prepared++;
            cardsOut += what == Ports.What.NOT_GAME ? 1 : 0;  // the others were prepared before
            clearing = null;
            say(Message.Kind.SUCCESS, Message.Key.CARD_PREPARED, 0, prepared);
        }
    }

    /** The Game Master said yes, for this card. */
    private boolean sure(Ports.Card card) {
        return clearingSure && card.id().equals(clearing);
    }

    private void askToClear(Ports.Card card, boolean reused) {
        clearing = card.id();
        overwriting = reused;
        clearingTeam = reused ? 0 : card.team();
        clearingSure = false;
        message = null;
        changed();
    }

    /** Not during the game: then the cards are with the carriers (G77). */
    public boolean canLoseCards() {
        return cardsOut > 0 && cardMode == CardMode.RESTORE && phase() != Phase.RUNNING;
    }

    public void cardsLost() {
        if (canLoseCards()) {
            int count = cardsOut;
            cardsOut = 0;
            say(Message.Kind.SUCCESS, Message.Key.CARDS_LOST, 0, count);
        }
    }

    private void addCard(Ports.Card card, Ports.What what) {
        if (playable(what)) {
            myCards++;
            say(Message.Kind.SUCCESS, Message.Key.CARD_ADDED, 0, myCards);
        }
    }

    /** The card may be gone already, so this is about what was on it before. */
    private boolean done(Ports.Card card, Ports.What what, Ports.Outcome outcome) {
        switch (outcome) {
            case MOVED:
                warn(Message.Key.MOVED);
                return false;
            case HALF:
                half = card.id();
                halfSeen = false;
                halfDisc = what == Ports.What.TOKEN ? "" + card.team() : "";
                say(Message.Kind.ERROR, Message.Key.HALF, 0, 0, Message.Move.SAME_CARD, halfDisc);
                return false;
            case INVALID:
                say(Message.Kind.ERROR, Message.Key.INVALID_TOKEN, 0, 0);
                return false;
            default:
                if (card.id().equals(half)) {
                    half = null;
                }
                return true;
        }
    }

    /** The screen that takes the token of the card that was just checked, or null (G36). */
    public Screen takeChecked() {
        if (checked != Ports.What.TOKEN || phase() != Phase.RUNNING) {
            return null;
        }
        if (tabs().contains(Screen.HUNT) && checkedTeam != team) {
            return Screen.HUNT;
        }
        return role == Role.RECEIVER && checkedTeam == team ? Screen.RECEIVE : null;
    }

    public void setCardMode(CardMode mode) {
        cardMode = mode;
        clearing = null;
        changed();
    }

    /** True if the Game Master has to say whether the real token on a card may be cleared, or has said so. */
    public boolean clearing() {
        return clearing != null;
    }

    /** With true, the same card must be held against the phone again. */
    public void clearAnyway(boolean sure) {
        clearingSure = sure;
        if (!sure) {
            clearing = null;
        }
        changed();
    }

    public Link.Problem setLink(String text) {
        Link.Problem problem = Link.check(text);
        if (problem == Link.Problem.NONE) {
            link = Link.tidy(text);
            changed();
        }
        return problem;
    }

    // --- joining and the team ---

    public void scanned(Ports.Code code) {
        question = Question.NONE;
        asked = null;
        if (busy || role == Role.MASTER) {
            return;
        }
        if (code.state != Ports.CodeState.OK) {
            say(code.state == Ports.CodeState.OLD ? Message.Kind.WARNING : Message.Kind.ERROR,
                    code.state == Ports.CodeState.OLD ? Message.Key.CODE_OLD : Message.Key.CODE_WRONG, 0, 0);
        } else if (role == Role.NONE) {
            enter(code);
        } else if (code.role != role || code.team != team || !(code.game.equals(gameId) || gameId.isEmpty())) {
            ask(Question.OTHER_GAME, code);
        } else if (role == Role.LEADER && code.leader <= leader) {
            if (replaced || code.leader < leader) {
                say(Message.Kind.ERROR, replaced ? Message.Key.REPLACED : Message.Key.CODE_USED, 0, 0);
            } else {
                say(Message.Kind.SUCCESS, Message.Key.JOINED_LEADER, team, 0);
            }
        } else if (code.leader == leader) {
            warn(Message.Key.SAME_LEADER);
        } else if (code.leader < leader) {
            ask(Question.OLD_LEADER, code);
        } else {
            otherLeader(code);
        }
    }

    private void ask(Question what, Ports.Code code) {
        question = what;
        asked = code;
        message = null;
        changed();
        if (listener != null) {
            listener.ask(what);
        }
    }

    /** Another game takes the place of this one: then its tokens go (G74). */
    public boolean losesTokens() {
        return asked != null && !asked.game.equals(gameId);
    }

    /** The answer to the question about the scanned code. */
    public void answer(boolean yes) {
        Question what = question;
        Ports.Code code = asked;
        question = Question.NONE;
        asked = null;
        if (yes && what == Question.OLD_LEADER) {
            otherLeader(code);
        } else if (yes && what == Question.OTHER_GAME) {
            enter(code);
        }
    }

    /** Only if the screen gets another colour, it fills with it. */
    private Message.Move joining(Ports.Code code) {
        return role == Role.NONE || team != code.team ? Message.Move.JOIN : Message.Move.NONE;
    }

    private void enter(Ports.Code code) {
        if (code.role != Role.LEADER) {
            Message.Move move = joining(code);
            join(code, code.role == Role.HUNTER ? Kind.HUNTERS : Kind.HUNTED);
            say(Message.Kind.SUCCESS, code.role == Role.HUNTER ? Message.Key.JOINED_HUNTER
                    : Message.Key.JOINED_RECEIVER, code.team, 0, move, "");
            return;
        }
        Kind known = Kind.UNDECIDED;
        for (Kept last : kept) {
            if (last.role == Role.LEADER && last.team == code.team && last.game.equals(code.game)
                    && (last.leader == code.leader || last.tokens() > 0)) {
                known = last.kind;
            }
        }
        joinAsLeader(code, known);
    }

    /** Asks for the kind first, unless this phone knows it: tokens from hunters show that the team hunts (G82). */
    private void joinAsLeader(Ports.Code code, Kind known) {
        if (known == Kind.UNDECIDED) {
            ask(Question.KIND, code);
            return;
        }
        boolean again = role == Role.LEADER && team == code.team && (code.game.equals(gameId) || gameId.isEmpty());  // this phone leads its team again
        talk(answer -> contact.joinAsLeader(known, answer), Message.Key.CODE_USED, () -> {
            Message.Move move = joining(code);
            if (again) {
                follow(code);
                replaced = handedInAll = false;
                handedOut = 0;  // a new leader gets the full limit (D3)
                if (kind != known && !hasTokens()) {  // a hunter can have handed in while the phones connected
                    setKind(known);
                }
                told = kind == known;
            } else {
                join(code, known);
                told = true;
            }
            leaderJoined(code, move);
        });
    }

    private boolean hasTokens() {
        return received > 0 || held > 0;
    }

    /** What the code says about the team, for the question: UNDECIDED if the leader decides. */
    public Kind askedKind() {
        return asked == null ? Kind.UNDECIDED : asked.kind;
    }

    public int askedTeam() {
        return asked == null ? 0 : asked.team;
    }

    /** The answer to the question which kind of team it is: now the phone joins (G82). */
    public void joinAs(Kind chosen) {
        Ports.Code code = asked;
        if (question == Question.KIND && chosen != Kind.UNDECIDED && !busy) {
            question = Question.NONE;
            asked = null;
            boolean tokens = role == Role.LEADER && team == code.team && hasTokens();  // one can have come in since the question
            joinAsLeader(code, tokens ? kind : chosen);
        }
    }

    private void leaderJoined(Ports.Code code, Message.Move move) {
        say(Message.Kind.SUCCESS, Message.Key.JOINED_LEADER, code.team, 0, move, "");
        if (code.leader > 1) {
            warn(Message.Key.LEADER_REPLACED);
        }
    }

    /** Same game, team and role, but another leader: everything is kept (G71). */
    private void otherLeader(Ports.Code code) {
        if (role == Role.LEADER) {
            joinAsLeader(code, hasTokens() ? kind : Kind.UNDECIDED);
            return;
        }
        boolean higher = code.leader > leader;
        follow(code);
        held += handedIn;  // this leader has nothing yet; receivers hand in to the Game Master, so nothing changes for them
        if (role == Role.HUNTER) {
            handedIn = 0;
        }
        say(Message.Kind.SUCCESS, higher ? Message.Key.NEW_LEADER : role == Role.HUNTER ? Message.Key.JOINED_HUNTER
                : Message.Key.JOINED_RECEIVER, team, 0);
    }

    private void follow(Ports.Code code) {
        leader = code.leader;
        gameId = code.game;
        joinedLink = safe(code.link);
        noAnswers = 0;
    }

    /** A scanned address is only used if the Game Master could have entered it. */
    private static String safe(String text) {
        return Link.check(text) == Link.Problem.NONE ? Link.tidy(text) : "";
    }

    /** The web address of this game: for online help, and for the codes that this phone shows (G64). Empty if there is none. */
    public String gameLink() {
        return role == Role.MASTER ? link : joinedLink;
    }

    private void join(Ports.Code code, Kind newKind) {
        keep();
        kept.removeIf(old -> !old.game.equals(code.game));
        reset();
        role = code.role;
        team = code.team;
        kind = newKind;
        animal = code.team - 1;
        follow(code);
        startAt = now() + 15 * MINUTE;
        endAt = startAt + 60 * MINUTE;
        for (Kept last : new ArrayList<>(kept)) {
            startAt = last.start;
            endAt = last.end;
            if (last.role == role && last.team == team) {
                takeBack(last);
                kept.remove(last);
            }
        }
        screen = role == Role.LEADER ? Screen.TEAM : tabs().get(0);  // a leader first adds players and cards
    }

    /** The tokens of this game are still on the phone (G74). */
    private void takeBack(Kept last) {
        animal = last.animal;
        boolean same = last.leader == leader;  // another leader has nothing yet
        if (role == Role.HUNTER) {
            held = same ? last.open : last.tokens();
            handedIn = same ? last.handedIn : 0;
        } else {
            received = last.tokens();
            handedInAll = role == Role.RECEIVER && last.open == 0 && last.handedIn > 0;
        }
        if (role == Role.LEADER) {
            started = same && last.started;
            handedOut = same ? last.handedOut : 0;
            limit = last.limit;
            myCards = last.myCards;
        }
    }

    /** Remembers what this phone has, before it leaves the game. */
    private void keep() {
        if (role == Role.NONE || role == Role.MASTER) {
            return;
        }
        Kept last = new Kept();
        last.role = role;
        last.kind = kind;
        last.team = team;
        last.animal = animal;
        last.game = gameId;
        last.leader = leader;
        last.start = startAt;
        last.end = endAt;
        last.handedOut = handedOut;
        last.limit = limit;
        last.myCards = myCards;
        last.started = started;
        if (role == Role.HUNTER) {
            last.open = held;
            last.handedIn = handedIn;
        } else {
            last.open = held + (handedInAll ? 0 : received);  // a leader who hunts too hands in for the whole team
            last.handedIn = handedInAll ? received : 0;
        }
        kept.add(0, last);
    }

    /** The game that this phone is in, or was in last. */
    public String lastGame() {
        return role == Role.NONE && !kept.isEmpty() ? kept.get(0).game : gameId;
    }

    /** What was left last, also without tokens, or null. */
    public Kept last() {
        return kept.isEmpty() ? null : kept.get(0);
    }

    /** What can be handed in again from the Join screen: usually one, or more if this phone had several roles in that game. */
    public List<Kept> toHandInAgain() {
        List<Kept> result = new ArrayList<>();
        for (Kept last : kept) {
            if (role == Role.NONE && last.tokens() > 0) {
                result.add(last);
            }
        }
        return result;
    }

    /** A card whose token was only half taken: without it, that token is lost when leaving. */
    public int cardsToTapAgain() {
        return half == null ? 0 : 1;
    }

    /** Another kind can be chosen until the start, also if the leader started early (G82). */
    public boolean canChangeKind() {
        return leads() && !replaced && kind != Kind.UNDECIDED && phase() == Phase.BEFORE && !started;
    }

    /** Changes the kind, or chooses it for the team that the Game Master leads. */
    public void chooseKind(Kind chosen) {
        if (chosen == kind || chosen == Kind.UNDECIDED) {
            return;
        }
        if (kind != Kind.UNDECIDED && !canChangeKind()) {
            warn(Message.Key.KIND_FIXED);  // the game started while the question was open
            return;
        }
        setKind(chosen);
        if (leading) {
            teams[team].kind = chosen;
            teams[team].told = true;
            if (teams[team].set != Kind.UNDECIDED) {
                teams[team].set = chosen;  // it is the Game Master's own choice
            }
        }
        changed();
    }

    private void setKind(Kind chosen) {
        kind = chosen;
        alsoHunts = false;
        started = false;
        told = false;
        addingCards = false;
        fixScreen();
    }

    public void setAlsoHunts(boolean value) {
        alsoHunts = value;
        fixScreen();
        changed();
    }

    public void start() {
        started = true;
        delayed = false;
        changed();
    }

    public void waitForStart() {
        delayed = true;
        changed();
    }

    // --- handing in ---

    /** Tokens that this phone still has to hand in. */
    public int toDo() {
        switch (role) {
            case HUNTER:
                return held;
            case RECEIVER:
                return handedInAll ? 0 : received;
            case MASTER:
            case LEADER:
                return !leads() || replaced ? 0 : held + (handedInAll ? 0 : received);
            default:
                return 0;
        }
    }

    /** A hunter hands in to the leader. A leader who also hunts simply adds them. */
    public void handInHeld() {
        if (held == 0) {
            return;
        }
        int count = held;
        if (leads()) {
            received += count;
            collected = last(collected + discs(captured, count));
            handedIn += count;
            held = 0;
            ownTeamOpen();
            handedInAll = false;
            score();
            say(Message.Kind.SUCCESS, Message.Key.HANDED_IN, 0, count);
            return;
        }
        String sent = discs(captured, count);
        talk(answer -> contact.handIn(team, count, answer), Message.Key.REFUSED, () -> {
            held -= count;
            handedIn += count;
            say(Message.Kind.SUCCESS, Message.Key.HANDED_IN, 0, count, Message.Move.PHONE_OUT, sent);
        });
    }

    /** A receiver, or the leader of a hunters' team, hands in to the Game Master after the end. */
    public void handInReceived() {
        int count = received;
        if (leading) {  // the Game Master's own team: nothing has to be sent
            countOwn();
            say(Message.Kind.SUCCESS, Message.Key.TEAM_HANDED_IN, team, count);
            return;
        }
        String sent = discs(role == Role.RECEIVER ? "00000".replace("0", "" + team) : collected, count);  // not what comes in meanwhile
        talk(answer -> contact.handIn(0, count, answer), role == Role.LEADER ? Message.Key.REPLACED : Message.Key.REFUSED_MASTER, () -> {
            handedInAll = received == count;  // more can come in meanwhile
            told = true;  // the tokens show which kind of team it is
            say(Message.Kind.SUCCESS, Message.Key.HANDED_IN, 0, count, Message.Move.PHONE_OUT, sent);
        });
    }

    /** From the Join screen, after the game: everything once more, to the same leader or Game Master (G74). */
    public void handInAgain(Kept last) {
        int count = last.tokens();
        if (!toHandInAgain().contains(last)) {
            return;
        }
        boolean toLeader = last.role == Role.HUNTER;
        talk(answer -> contact.handIn(toLeader ? last.team : 0, count, answer), toLeader ? Message.Key.REFUSED
                : last.role == Role.LEADER ? Message.Key.REPLACED : Message.Key.REFUSED_MASTER, () -> {
            last.handedIn = count;
            last.open = 0;
            say(Message.Kind.SUCCESS, Message.Key.HANDED_IN, 0, count, Message.Move.PHONE_OUT, discs("", count));
        });
    }

    /** The Game Master's phone doesn't know yet whether this team is hunted or hunters. */
    public boolean canTell() {
        return role == Role.LEADER && kind != Kind.UNDECIDED && !told && !replaced;
    }

    public void tellMaster() {
        if (canTell()) {
            talk(answer -> contact.tellKind(kind, answer), Message.Key.REPLACED, () -> {
                told = true;
                say(Message.Kind.SUCCESS, Message.Key.KIND_TOLD, 0, 0);
            });
        }
    }

    private interface Talk {
        void start(Ports.Answer answer);
    }

    private void talk(Talk talk, Message.Key refusal, Runnable whenDone) {
        if (busy) {
            return;
        }
        if (!bluetooth) {
            warn(Message.Key.BLUETOOTH_OFF);
            return;
        }
        busy = true;
        asking = linked = false;
        message = null;
        int mine = ++exchange;
        changed();
        talk.start(new Ports.Answer() {
            /** False if it comes too late: after Stop, or after the answer. */
            private boolean stop() {
                if (!busy || mine != exchange) {
                    return false;
                }
                busy = asking = linked = false;
                return true;
            }

            private void show(boolean on) {
                if (busy && mine == exchange) {
                    asking = on;
                    changed();
                }
            }

            @Override
            public void asks() {
                show(true);
            }

            @Override
            public void chosen() {
                show(false);
            }

            @Override
            public void connected() {
                if (busy && mine == exchange) {
                    linked = true;
                    asking = false;
                    changed();
                }
            }

            @Override
            public void cancelled() {
                if (stop()) {
                    halfBack();
                    changed();
                }
            }

            @Override
            public void done() {
                if (stop()) {
                    noAnswers = 0;
                    whenDone.run();
                }
            }

            @Override
            public void notTold() {
                if (stop()) {
                    noAnswers = 0;
                    whenDone.run();
                    told = false;
                    changed();
                }
            }

            @Override
            public void none() {
                if (stop()) {
                    // Only a hunter can solve this by scanning another code.
                    noAnswers = refusal == Message.Key.REFUSED ? noAnswers + 1 : 0;
                    warn(noAnswers > 1 ? Message.Key.NO_ANSWER_AGAIN : Message.Key.NO_ANSWER);
                }
            }

            @Override
            public void refused() {
                if (stop()) {
                    if (refusal == Message.Key.REPLACED && role == Role.LEADER) {
                        replaced = true;
                        fixScreen();
                    }
                    say(Message.Kind.ERROR, refusal, 0, 0);
                }
            }
        });
    }

    public void stopTalking() {
        busy = asking = linked = false;
        contact.stop();
        halfBack();
        changed();
    }

    public void setMasterReceiving(boolean on) {
        if (on && !bluetooth) {
            warn(Message.Key.BLUETOOTH_OFF);
            return;
        }
        masterReceiving = on;
        changed();
    }

    /** A leader of hunters receives by itself, without a button. */
    public boolean receiving() {
        return leads() && kind == Kind.HUNTERS && bluetooth && !replaced;
    }

    /** A hunter close by hands in to this leader. */
    public void hunterHandsIn(int tokens) {
        hunterHandsIn(tokens, "");
    }

    /** With the teams that the last of these tokens came from, as digits. */
    public void hunterHandsIn(int tokens, String from) {
        if (receiving()) {
            received += tokens;
            collected = last(collected + discs(from, tokens));
            ownTeamOpen();
            handedInAll = false;
            score();
            say(Message.Kind.SUCCESS, Message.Key.RECEIVED, 0, tokens, Message.Move.PHONE_IN, discs(from, tokens));
        }
    }

    /** The Game Master's own team got more tokens, so it has to be counted again. */
    private void ownTeamOpen() {
        if (leading && handedInAll) {
            teams[team].finished--;
        }
    }

    /** Adds what this phone received for the own team to what its other phones handed in. */
    private void countOwn() {
        Team t = teams[team];
        t.kind = Kind.HUNTERS;
        t.tokens += received - ownTokens;
        t.phones += ownPhone ? 0 : 1;
        t.finished++;
        t.closed = false;
        ownTokens = received;
        ownPhone = handedInAll = true;
    }

    private void score() {
        if (sendScore && (role == Role.RECEIVER || leads())) {
            contact.sendScore(team, received);
        }
    }

    // --- the Game Master ---

    public void createGame() {
        reset();
        kept.clear();
        clearTeams();
        role = Role.MASTER;
        configured = false;
        startAt = (now() / (5 * MINUTE) + 4) * 5 * MINUTE;
        endAt = startAt + 60 * MINUTE;
        screen = Screen.GAME;
        changed();
    }

    public void ready() {
        configured = true;
        screen = Screen.TEAMS;
        changed();
    }

    public void moveStart(int minutes) {
        startAt = Math.max(now(), startAt + minutes * MINUTE);
        endAt = Math.max(endAt, startAt + 10 * MINUTE);
        changed();
    }

    public void moveEnd(int minutes) {
        endAt = Math.max(startAt + 10 * MINUTE, endAt + minutes * MINUTE);
        changed();
    }

    public void setTeamCount(int count) {
        teamCount = Math.max(2, Math.min(MAX_TEAMS, count));
        changed();
    }

    /** The next animal that no other team has. */
    public void nextAnimal(int which) {
        boolean taken;
        do {
            teams[which].animal = (teams[which].animal + 1) % ANIMALS;
            taken = false;
            for (int i = 1; i <= MAX_TEAMS; i++) {
                taken |= i != which && teams[i].animal == teams[which].animal;
            }
        } while (taken);
        changed();
    }

    /** Hunted, hunters, or the leader decides. Only while making the game (G81). */
    public void nextKind(int which) {
        if (role == Role.MASTER && !configured) {
            Kind[] kinds = Kind.values();
            teams[which].set = teams[which].kind = kinds[(teams[which].set.ordinal() + 1) % kinds.length];
            changed();
        }
    }

    public void teamJoins(int which) {
        if (role == Role.MASTER && which >= 1 && which <= teamCount) {
            teams[which].joined = true;
            say(Message.Kind.SUCCESS, Message.Key.TEAM_JOINED, which, 0);
        }
    }

    /** The leader's phone tells which kind of team it is. */
    public void teamTells(int which, Kind told) {
        if (role == Role.MASTER && which >= 1 && which <= teamCount && teams[which].joined) {
            Team t = teams[which];
            if (t.tokens == 0) {  // or the tokens show what kind it is (H8 in the contract)
                t.kind = told;
            }
            t.told = true;
            if (t.changed() && t.kind == told) {  // G83
                say(Message.Kind.WARNING, told == Kind.HUNTED ? Message.Key.TEAM_NOW_HUNTED : Message.Key.TEAM_NOW_HUNTERS, which, 0);
            } else {
                say(Message.Kind.SUCCESS, Message.Key.TEAM_KIND, which, 0);
            }
        }
    }

    /** The Game Master leads this team too. Only one team, and only one without a leader. */
    public void lead(int which) {
        if (role == Role.MASTER && configured && !leading && !teams[which].joined) {
            leading = true;
            team = which;
            animal = teams[which].animal;
            kind = teams[which].kind;  // the Game Master's own choice, or what an earlier leader told
            teams[which].joined = true;
            teams[which].told = kind != Kind.UNDECIDED;
            if (teams[which].set != Kind.UNDECIDED) {
                teams[which].set = kind;  // leading it, the Game Master goes along with what an earlier leader told
            }
            clearOwn();
            screen = Screen.TEAM;
            say(Message.Kind.SUCCESS, Message.Key.JOINED_LEADER, which, 0);
        }
    }

    public void replaceLeader(int which) {
        Team t = teams[which];
        if (leading && which == team) {
            if (received > ownTokens) {
                countOwn();
            }
            clearOwn();
            leading = false;
            team = 0;
            kind = Kind.UNDECIDED;
        }
        t.joined = false;
        t.closed = false;
        t.leader++;
        if (t.kind != Kind.HUNTED) {
            t.phones = t.finished = 0;  // a replaced leader no longer counts, but the tokens do; receivers stay
        }
        fixScreen();
        changed();
    }

    /** The Game Master starts or stops leading a team: nothing of one team may count for another. */
    private void clearOwn() {
        held = handedIn = received = handedOut = myCards = ownTokens = 0;
        ownPhone = handedInAll = started = delayed = alsoHunts = false;
        captured = collected = "";
    }

    /** A phone of a team handed in: how far the team is now, all its phones together (G75). */
    public void teamHandsIn(int which, Kind handedInAs, int tokens, int phones, int finished) {
        if (role != Role.MASTER || !masterReceiving || which < 1 || which > teamCount || !teams[which].plays()) {
            return;
        }
        Team t = teams[which];
        t.kind = handedInAs;
        t.tokens = tokens;
        t.phones = phones;
        t.finished = finished;
        t.closed = false;
        if (t.handedIn()) {
            say(Message.Kind.SUCCESS, Message.Key.TEAM_HANDED_IN, which, tokens);
        } else {
            changed();
        }
    }

    /** For a phone that broke, before handing in or halfway. What was received still counts. Not for the own team. */
    public boolean canClose(int which) {
        return role == Role.MASTER && phase() == Phase.OVER && teams[which].plays() && !teams[which].handedIn()
                && !(leading && which == team);
    }

    public void closeTeam(int which) {
        if (canClose(which)) {
            teams[which].closed = true;
            say(Message.Kind.SUCCESS, Message.Key.TEAM_CLOSED, which, teams[which].tokens);
        }
    }

    /** Teams of which nothing is known: no tokens, and no leader who told the kind. */
    public List<Integer> unknownTeams() {
        List<Integer> unknown = new ArrayList<>();
        for (int i = 1; i <= teamCount; i++) {
            if (teams[i].plays() && teams[i].kind == Kind.UNDECIDED) {
                unknown.add(i);
            }
        }
        return unknown;
    }

    /** True if every team that joined is of the same kind. */
    public boolean oneKind() {
        boolean hunted = false, hunters = false;
        for (int i = 1; i <= teamCount; i++) {
            hunted |= teams[i].joined && teams[i].kind == Kind.HUNTED;
            hunters |= teams[i].joined && teams[i].kind == Kind.HUNTERS;
        }
        return hunted != hunters && countJoined() > 1 && unknownTeams().isEmpty();
    }

    public int countJoined() {
        int count = 0;
        for (int i = 1; i <= teamCount; i++) {
            count += teams[i].joined ? 1 : 0;
        }
        return count;
    }

    public boolean complete() {
        for (int i = 1; i <= teamCount; i++) {
            if (teams[i].plays() && !teams[i].handedIn()) {
                return false;
            }
        }
        return true;
    }

    public int total(Kind which) {
        int total = 0;
        for (Rank rank : ranking(which)) {
            total += rank.tokens;
        }
        return total;
    }

    /** Best first. Teams with the same number share a place (G48). */
    public List<Rank> ranking(Kind which) {
        List<Integer> order = new ArrayList<>();
        for (int i = 1; i <= teamCount; i++) {
            if (teams[i].plays() && teams[i].kind == which) {
                order.add(i);
            }
        }
        Collections.sort(order, (a, b) -> teams[b].tokens - teams[a].tokens);
        List<Rank> result = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            int tokens = teams[order.get(i)].tokens;
            int place = i > 0 && result.get(i - 1).tokens == tokens ? result.get(i - 1).place : i + 1;
            result.add(new Rank(place, order.get(i), tokens));
        }
        return result;
    }

    // --- messages and saving ---

    private void warn(Message.Key key) {
        say(Message.Kind.WARNING, key, 0, 0);
    }

    private void say(Message.Kind messageKind, Message.Key key, int messageTeam, int number) {
        say(messageKind, key, messageTeam, number, Message.Move.NONE, "");
    }

    private void say(Message.Kind messageKind, Message.Key key, int messageTeam, int number, Message.Move move, String discs) {
        message = new Message(messageKind, key, messageTeam, number, move, discs);
        if (role != Role.NONE && messageKind == Message.Kind.SUCCESS) {
            note(message);
        }
        if (listener != null) {
            listener.message(message);
        }
        changed();
    }

    private void note(Message about) {
        events.add(0, new Event(now(), about));
        unseen = true;
        if (events.size() > 20) {
            events.remove(20);
        }
    }

    /** One disc for each token, and at most five. Of these, the last ones are known. */
    private static String discs(String from, int tokens) {
        int count = Math.min(tokens, Message.MOST_DISCS);
        String all = "00000".substring(0, count) + (from == null ? "" : from.replaceAll("[^1-7]", "0"));  // it comes from another phone
        return all.substring(all.length() - count);
    }

    private static String last(String digits) {
        return digits.substring(Math.max(0, digits.length() - Message.MOST_DISCS));
    }

    /** Tapped, or its time is over. Under another message, the one about a card that is half taken comes back (G18). */
    public void dismiss() {
        if (message != null && message.key == Message.Key.HALF) {
            halfSeen = true;  // it has no time, so this was a tap
        }
        message = message != null && askHalf() ? halfMessage() : null;
        changed();
    }

    /** Talking to another phone is stopped, without a message. */
    private void halfBack() {
        if (message == null && askHalf()) {
            message = halfMessage();
        }
    }

    /** The same card must come back, and the user hasn't tapped that message away. */
    public boolean askHalf() {
        return half != null && !halfSeen;
    }

    private Message halfMessage() {
        return new Message(Message.Kind.ERROR, Message.Key.HALF, 0, 0, Message.Move.SAME_CARD, halfDisc);
    }

    /** The screen is built again, for another theme or language: what isn't saved goes on too. */
    public void goOnFrom(Game before) {
        message = before.message;
        half = before.half;
        halfSeen = before.halfSeen;
        halfDisc = before.halfDisc;
        question = before.question;
        asked = before.asked;
    }

    public void changed() {
        dimmed &= canDim();
        save();
        if (listener != null) {
            listener.changed();
        }
    }

    public void leave() {
        if (busy) {
            contact.stop();
        }
        keep();
        reset();
        startAt = endAt = 0;
        changed();
    }

    private void reset() {
        role = Role.NONE;
        team = animal = held = handedIn = received = handedOut = limit = myCards = prepared = restored = 0;
        kind = Kind.UNDECIDED;
        started = delayed = alsoHunts = handedInAll = configured = false;
        captured = collected = "";
        ownPhone = busy = asking = linked = told = replaced = masterReceiving = addingCards = unseen = leading = false;
        cardMode = CardMode.PREPARE;
        sendScore = true;
        checked = null;
        dimmed = clearingSure = overwriting = false;
        leader = noAnswers = ownTokens = 0;
        gameId = "";
        question = Question.NONE;
        asked = null;
        half = clearing = null;
        joinedLink = "";
        message = null;
        events.clear();
        screen = Screen.JOIN;
    }

    private void save() {
        StringBuilder text = new StringBuilder();
        Object[] values = {role, team, kind, startAt, endAt, animal, held, handedIn, received, handedOut, limit, myCards,
                started, delayed, alsoHunts, sendScore, handedInAll, configured, newKey, teamCount, prepared, restored, leading};
        for (Object value : values) {
            text.append(value).append(' ');
        }
        for (int i = 1; i <= MAX_TEAMS; i++) {
            Team t = teams[i];
            text.append(t.animal + "," + t.joined + "," + t.closed + "," + t.kind + "," + t.tokens + "," + t.phones + "," + t.finished
                    + "," + t.leader + "," + t.set + "," + t.told).append(' ');
        }
        text.append(link.isEmpty() ? "-" : link).append(' ').append(joinedLink.isEmpty() ? "-" : joinedLink).append(' ');
        text.append(leader + "," + told + "," + replaced + "," + cardsOut + "," + ownPhone + "," + ownTokens + "," + gameId
                + "," + captured + "," + collected);
        for (Kept k : kept) {
            text.append(' ').append(k.role + "," + k.kind + "," + k.team + "," + k.animal + "," + k.leader + "," + k.open + ","
                    + k.handedIn + "," + k.handedOut + "," + k.limit + "," + k.myCards + "," + k.started + "," + k.start + "," + k.end
                    + "," + k.game);
        }
        store.save(text.toString());
    }

    private void load() {
        String text = store.load();
        if (text == null) {
            return;
        }
        try {
            String[] v = text.split(" ");
            int n = 0;
            role = Role.valueOf(v[n++]);
            team = Integer.parseInt(v[n++]);
            kind = Kind.valueOf(v[n++]);
            startAt = Long.parseLong(v[n++]);
            endAt = Long.parseLong(v[n++]);
            animal = Integer.parseInt(v[n++]);
            held = Integer.parseInt(v[n++]);
            handedIn = Integer.parseInt(v[n++]);
            received = Integer.parseInt(v[n++]);
            handedOut = Integer.parseInt(v[n++]);
            limit = Integer.parseInt(v[n++]);
            myCards = Integer.parseInt(v[n++]);
            started = Boolean.parseBoolean(v[n++]);
            delayed = Boolean.parseBoolean(v[n++]);
            alsoHunts = Boolean.parseBoolean(v[n++]);
            sendScore = Boolean.parseBoolean(v[n++]);
            handedInAll = Boolean.parseBoolean(v[n++]);
            configured = Boolean.parseBoolean(v[n++]);
            newKey = Boolean.parseBoolean(v[n++]);
            teamCount = Integer.parseInt(v[n++]);
            prepared = Integer.parseInt(v[n++]);
            restored = Integer.parseInt(v[n++]);
            leading = Boolean.parseBoolean(v[n++]);
            for (int i = 1; i <= MAX_TEAMS; i++) {
                String[] t = v[n++].split(",");
                teams[i].animal = Integer.parseInt(t[0]);
                teams[i].joined = Boolean.parseBoolean(t[1]);
                boolean third = Boolean.parseBoolean(t[2]);
                teams[i].kind = Kind.valueOf(t[3]);
                teams[i].tokens = Integer.parseInt(t[4]);
                if (t.length > 5) {
                    teams[i].closed = third;
                    teams[i].phones = Integer.parseInt(t[5]);
                    teams[i].finished = Integer.parseInt(t[6]);
                    teams[i].leader = Integer.parseInt(t[7]);
                    teams[i].set = t.length > 8 ? Kind.valueOf(t[8]) : Kind.UNDECIDED;
                    teams[i].told = t.length > 9 ? Boolean.parseBoolean(t[9]) : teams[i].kind != Kind.UNDECIDED;
                } else {  // the previous version saved there whether the team had handed in
                    teams[i].phones = teams[i].finished = third ? 1 : 0;
                    teams[i].told = teams[i].kind != Kind.UNDECIDED;
                }
            }
            link = v.length > n && !v[n].equals("-") ? v[n] : "";
            n++;
            joinedLink = v.length > n && !v[n].equals("-") ? v[n] : "";
            n++;
            if (v.length > n) {
                String[] more = v[n++].split(",", -1);
                leader = Integer.parseInt(more[0]);
                told = Boolean.parseBoolean(more[1]);
                replaced = Boolean.parseBoolean(more[2]);
                cardsOut = Integer.parseInt(more[3]);
                ownPhone = Boolean.parseBoolean(more[4]);
                ownTokens = Integer.parseInt(more[5]);
                gameId = more[6];
                captured = more.length > 8 ? more[7] : "";
                collected = more.length > 8 ? more[8] : "";
            }
            while (v.length > n) {
                String[] k = v[n++].split(",", -1);
                Kept last = new Kept();
                last.role = Role.valueOf(k[0]);
                last.kind = Kind.valueOf(k[1]);
                last.team = Integer.parseInt(k[2]);
                last.animal = Integer.parseInt(k[3]);
                last.leader = Integer.parseInt(k[4]);
                last.open = Integer.parseInt(k[5]);
                last.handedIn = Integer.parseInt(k[6]);
                last.handedOut = Integer.parseInt(k[7]);
                last.limit = Integer.parseInt(k[8]);
                last.myCards = Integer.parseInt(k[9]);
                last.started = Boolean.parseBoolean(k[10]);
                last.start = Long.parseLong(k[11]);
                last.end = Long.parseLong(k[12]);
                last.game = k[13];
                kept.add(last);
            }
        } catch (RuntimeException e) {
            reset();  // saved by another version
            kept.clear();
            clearTeams();
        }
        screen = tabs().get(0);
    }
}
