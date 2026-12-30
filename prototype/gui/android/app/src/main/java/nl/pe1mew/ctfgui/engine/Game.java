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
        public boolean joined, handedIn;
        public Kind kind = Kind.UNDECIDED;
        public int tokens;
    }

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
    }

    public static final int MAX_TEAMS = 7, ANIMALS = 12;
    private static final long MINUTE = 60_000, LEAVE_AFTER = 5 * MINUTE;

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

    // State of this moment.
    private Screen screen = Screen.JOIN;
    public boolean busy, receiving, addingCards;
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
    /** The card with a real token that the Game Master wants to clear, or null (G60). */
    private String clearing;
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

    /** May tokens be loaded now? A leader can start by hand, earlier or later than planned. */
    public boolean handingOut() {
        return started && phase() != Phase.OVER;
    }

    /** Call about every second. */
    public void tick() {
        long now = now(), before = lastTick;
        lastTick = now;
        if (role == Role.NONE || (role == Role.MASTER && !configured) || now <= before) {
            return;
        }
        if (before < endAt && now >= endAt) {
            addingCards = false;
            fixScreen();
            say(Message.Kind.SUCCESS, Message.Key.OVER, 0, 0);
        } else if (before < endAt - MINUTE && now >= endAt - MINUTE) {
            say(Message.Kind.WARNING, Message.Key.ONE_MINUTE, 0, 0);
        } else if (before < endAt - 10 * MINUTE && now >= endAt - 10 * MINUTE) {
            say(Message.Kind.WARNING, Message.Key.TEN_MINUTES, 0, 0);
        } else if (before < startAt && now >= startAt) {
            fixScreen();
            if (leads() && kind == Kind.HUNTED && !started) {
                screen = Screen.HAND_OUT;
                changed();
            } else {
                say(Message.Kind.SUCCESS, Message.Key.STARTED, 0, 0);
            }
        }
        if (role != Role.MASTER && now >= endAt + LEAVE_AFTER && toDo() == 0) {
            leave();
        }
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
        dimmed = on && canDim();
        if (dimmed) {
            message = null;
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
        } else if (done(card, card.take())) {
            if (ownTeam) {
                received++;
                score();
                say(Message.Kind.SUCCESS, Message.Key.DELIVERED, 0, 0);
            } else {
                held++;
                say(Message.Kind.SUCCESS, Message.Key.CAPTURED, card.team(), 0);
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
        } else if (done(card, card.load())) {
            handedOut++;
            say(Message.Kind.SUCCESS, Message.Key.LOADED, 0, 0);
        }
    }

    private void prepare(Ports.Card card, Ports.What what) {
        if (what == Ports.What.OTHER_GAME) {
            warn(Message.Key.OTHER_GAME);
        } else if (cardMode == CardMode.RESTORE) {
            boolean playing = phase() == Phase.RUNNING;
            if (what == Ports.What.NOT_GAME) {
                warn(Message.Key.NOT_GAME_CARD);
            } else if (playing && what == Ports.What.TOKEN && !(clearingSure && card.id().equals(clearing))) {
                clearing = card.id();
                clearingTeam = card.team();
                clearingSure = false;
                message = null;
                changed();
            } else if (done(card, card.restore())) {
                restored++;
                clearing = null;
                if (playing) {
                    cardMode = CardMode.PREPARE;  // one card at a time, so that no other card is cleared by mistake
                }
                boolean copy = what == Ports.What.COPY;
                say(Message.Kind.SUCCESS, copy ? Message.Key.COPY_CLEARED : Message.Key.CARD_RESTORED, 0, restored);
            }
        } else if (what == Ports.What.COPY) {
            warn(Message.Key.COPY_RESTORE_FIRST);
        } else if (done(card, card.prepare(link))) {
            prepared++;
            say(Message.Kind.SUCCESS, Message.Key.CARD_PREPARED, 0, prepared);
        }
    }

    private void addCard(Ports.Card card, Ports.What what) {
        if (playable(what)) {
            myCards++;
            say(Message.Kind.SUCCESS, Message.Key.CARD_ADDED, 0, myCards);
        }
    }

    private boolean done(Ports.Card card, Ports.Outcome outcome) {
        switch (outcome) {
            case MOVED:
                warn(Message.Key.MOVED);
                return false;
            case HALF:
                half = card.id();
                say(Message.Kind.ERROR, Message.Key.HALF, 0, 0);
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
        if (code.state != Ports.CodeState.OK) {
            say(code.state == Ports.CodeState.OLD ? Message.Kind.WARNING : Message.Kind.ERROR,
                    code.state == Ports.CodeState.OLD ? Message.Key.CODE_OLD : Message.Key.CODE_WRONG, 0, 0);
            return;
        }
        if (code.role != Role.LEADER) {
            join(code.role, code.team, code.role == Role.HUNTER ? Kind.HUNTERS : Kind.HUNTED);
            joinedLink = safe(code.link);
            say(Message.Kind.SUCCESS, code.role == Role.HUNTER ? Message.Key.JOINED_HUNTER
                    : Message.Key.JOINED_RECEIVER, code.team, 0);
            return;
        }
        talk(answer -> contact.joinAsLeader(answer), () -> {
            join(Role.LEADER, code.team, Kind.UNDECIDED);
            joinedLink = safe(code.link);
            say(Message.Kind.SUCCESS, Message.Key.JOINED_LEADER, code.team, 0);
        });
    }

    /** A scanned address is only used if the Game Master could have entered it. */
    private static String safe(String text) {
        return Link.check(text) == Link.Problem.NONE ? Link.tidy(text) : "";
    }

    /** The web address of this game: for online help, and for the codes that this phone shows (G64). Empty if there is none. */
    public String gameLink() {
        return role == Role.MASTER ? link : joinedLink;
    }

    private void join(Role newRole, int newTeam, Kind newKind) {
        int keep = newTeam == team ? held + handedIn : 0;  // after a new leader, hand in everything again (G47)
        reset();
        role = newRole;
        team = newTeam;
        kind = newKind;
        animal = newTeam - 1;
        held = newRole == Role.HUNTER ? keep : 0;
        if (startAt == 0 || endAt < now()) {
            startAt = now() + 15 * MINUTE;
            endAt = startAt + 60 * MINUTE;
        }
        screen = tabs().get(0);
    }

    public void chooseKind(Kind chosen) {
        kind = chosen;
        if (leading) {
            teams[team].kind = chosen;
        }
        alsoHunts = false;
        started = false;
        addingCards = false;
        fixScreen();
        changed();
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
                return !leads() ? 0 : held + (kind == Kind.HUNTERS && !handedInAll ? received : 0);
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
            handedIn += count;
            held = 0;
            score();
            say(Message.Kind.SUCCESS, Message.Key.HANDED_IN, 0, count);
            return;
        }
        talk(answer -> contact.handIn(count, answer), () -> {
            held -= count;
            handedIn += count;
            say(Message.Kind.SUCCESS, Message.Key.HANDED_IN, 0, count);
        });
    }

    /** A receiver, or the leader of a hunters' team, hands in to the Game Master after the end. */
    public void handInReceived() {
        int count = received;
        if (leading) {  // the Game Master's own team: nothing has to be sent
            handedInAll = true;
            teams[team].tokens = count;
            teams[team].handedIn = true;
            say(Message.Kind.SUCCESS, Message.Key.TEAM_HANDED_IN, team, count);
            return;
        }
        talk(answer -> contact.handIn(count, answer), () -> {
            handedInAll = true;
            say(Message.Kind.SUCCESS, Message.Key.HANDED_IN, 0, count);
        });
    }

    private interface Talk {
        void start(Ports.Answer answer);
    }

    private void talk(Talk talk, Runnable whenDone) {
        if (!bluetooth) {
            warn(Message.Key.BLUETOOTH_OFF);
            return;
        }
        busy = true;
        message = null;
        changed();
        talk.start(new Ports.Answer() {
            @Override
            public void done() {
                if (busy) {
                    busy = false;
                    whenDone.run();
                }
            }

            @Override
            public void none() {
                if (busy) {
                    busy = false;
                    warn(Message.Key.NO_ANSWER);
                }
            }
        });
    }

    public void stopTalking() {
        busy = false;
        contact.stop();
        changed();
    }

    public void setReceiving(boolean on) {
        if (on && !bluetooth) {
            warn(Message.Key.BLUETOOTH_OFF);
            return;
        }
        receiving = on;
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

    /** A hunter close by hands in to this leader. */
    public void hunterHandsIn(int tokens) {
        if (leads() && kind == Kind.HUNTERS && receiving) {
            received += tokens;
            handedInAll = false;
            score();
            say(Message.Kind.SUCCESS, Message.Key.RECEIVED, 0, tokens);
        }
    }

    private void score() {
        if (sendScore && (role == Role.RECEIVER || leads())) {
            contact.sendScore(team, received);
        }
    }

    // --- the Game Master ---

    public void createGame() {
        reset();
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

    public void teamJoins(int which) {
        if (role == Role.MASTER && which >= 1 && which <= teamCount) {
            teams[which].joined = true;
            if (teams[which].kind == Kind.UNDECIDED) {
                teams[which].kind = which % 2 == 1 ? Kind.HUNTERS : Kind.HUNTED;
            }
            say(Message.Kind.SUCCESS, Message.Key.TEAM_JOINED, which, 0);
        }
    }

    /** The Game Master leads this team too. Only one team, and only one without a leader. */
    public void lead(int which) {
        if (role == Role.MASTER && configured && !leading && !teams[which].joined) {
            leading = true;
            team = which;
            animal = teams[which].animal;
            kind = Kind.UNDECIDED;
            teams[which].joined = true;
            teams[which].kind = Kind.UNDECIDED;
            screen = Screen.TEAM;
            say(Message.Kind.SUCCESS, Message.Key.JOINED_LEADER, which, 0);
        }
    }

    public void replaceLeader(int which) {
        if (leading && which == team) {
            leading = false;
            team = 0;
            kind = Kind.UNDECIDED;
        }
        teams[which].joined = false;
        changed();
    }

    public void teamHandsIn(int which, int tokens) {
        if (role == Role.MASTER && masterReceiving && which >= 1 && which <= teamCount && teams[which].joined) {
            teams[which].tokens = tokens;
            teams[which].handedIn = true;
            say(Message.Kind.SUCCESS, Message.Key.TEAM_HANDED_IN, which, tokens);
        }
    }

    /** True if every team that joined is of the same kind. */
    public boolean oneKind() {
        boolean hunted = false, hunters = false;
        for (int i = 1; i <= teamCount; i++) {
            hunted |= teams[i].joined && teams[i].kind == Kind.HUNTED;
            hunters |= teams[i].joined && teams[i].kind == Kind.HUNTERS;
        }
        return hunted != hunters && countJoined() > 1;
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
            if (teams[i].joined && !teams[i].handedIn) {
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
            if (teams[i].joined && teams[i].kind == which) {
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
        message = new Message(messageKind, key, messageTeam, number);
        if (role != Role.NONE && messageKind == Message.Kind.SUCCESS) {
            events.add(0, new Event(now(), message));
            unseen = true;
            if (events.size() > 20) {
                events.remove(20);
            }
        }
        if (listener != null) {
            listener.message(message);
        }
        changed();
    }

    public void dismiss() {
        message = null;
        changed();
    }

    public void changed() {
        dimmed &= canDim();
        save();
        if (listener != null) {
            listener.changed();
        }
    }

    public void leave() {
        reset();
        startAt = endAt = 0;
        changed();
    }

    private void reset() {
        role = Role.NONE;
        team = animal = held = handedIn = received = handedOut = limit = myCards = prepared = restored = 0;
        kind = Kind.UNDECIDED;
        started = delayed = alsoHunts = handedInAll = configured = false;
        busy = receiving = masterReceiving = addingCards = unseen = leading = false;
        cardMode = CardMode.PREPARE;
        sendScore = true;
        checked = null;
        dimmed = clearingSure = false;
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
            text.append(t.animal + "," + t.joined + "," + t.handedIn + "," + t.kind + "," + t.tokens).append(' ');
        }
        store.save(text.append(link.isEmpty() ? "-" : link).append(' ').append(joinedLink.isEmpty() ? "-" : joinedLink).toString());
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
                teams[i].handedIn = Boolean.parseBoolean(t[2]);
                teams[i].kind = Kind.valueOf(t[3]);
                teams[i].tokens = Integer.parseInt(t[4]);
            }
            link = v.length > n && !v[n].equals("-") ? v[n] : "";
            n++;
            joinedLink = v.length > n && !v[n].equals("-") ? v[n] : "";
        } catch (RuntimeException e) {
            reset();  // saved by another version
            clearTeams();
        }
        screen = tabs().get(0);
    }
}
