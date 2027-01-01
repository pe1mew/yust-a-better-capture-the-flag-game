import java.util.Arrays;

import nl.pe1mew.ctfgui.engine.Game;
import nl.pe1mew.ctfgui.engine.Game.Kind;
import nl.pe1mew.ctfgui.engine.Game.Role;
import nl.pe1mew.ctfgui.engine.Game.Screen;
import nl.pe1mew.ctfgui.engine.Link;
import nl.pe1mew.ctfgui.engine.Message;
import nl.pe1mew.ctfgui.engine.Message.Key;
import nl.pe1mew.ctfgui.engine.Message.Move;
import nl.pe1mew.ctfgui.engine.Ports;
import nl.pe1mew.ctfgui.engine.Ports.CodeState;
import nl.pe1mew.ctfgui.engine.Ports.Outcome;
import nl.pe1mew.ctfgui.engine.Ports.What;

/** Checks the behaviour against the rules in GUI-DESIGN.md, without a phone. */
public class EngineTest {
    static final String HELP = "https://example.org/help";
    static long now = 1_800_000_000_000L;
    static String saved;
    static boolean answers = true, hold, refuse;
    static int score = -1, sentTo = -1, sent, games;
    static String code = "g0";
    static Kind told;
    static Ports.Answer waiting;
    static Game game;

    static class Card implements Ports.Card {
        final What what;
        final int team;
        final Outcome outcome;
        int written;
        String id = "a", link = "";

        Card(What what, int team, Outcome outcome) { this.what = what; this.team = team; this.outcome = outcome; }
        public What look() { return what; }
        public int team() { return team; }
        public String id() { return id; }
        public Outcome take() { written++; return outcome; }
        public Outcome load() { written++; return outcome; }
        public Outcome prepare(String link) { written++; this.link = link; return outcome; }
        public Outcome restore() { written++; return outcome; }
    }

    static Card token(int team) { return new Card(What.TOKEN, team, Outcome.DONE); }
    static Card copy(int team) { return new Card(What.COPY, team, Outcome.DONE); }
    static Card empty(int team) { return new Card(What.EMPTY, team, Outcome.DONE); }

    static Game open() {
        return new Game(() -> now, new Ports.Contact() {
            public void handIn(int toTeam, int tokens, Ports.Answer a) { sentTo = toTeam; sent = tokens; answer(a); }
            public void tellKind(Kind kind, Ports.Answer a) { told = kind; answer(a); }
            public void joinAsLeader(Kind kind, Ports.Answer a) { told = kind; answer(a); }
            public void stop() { }
            public void sendScore(int team, int tokens) { score = tokens; }
            void answer(Ports.Answer a) { if (hold) waiting = a; else if (refuse) a.refused(); else if (answers) a.done(); else a.none(); }
        }, new Ports.Store() {
            public String load() { return saved; }
            public void save(String text) { saved = text; }
        });
    }

    static void expect(String label, boolean ok) {
        System.out.println((ok ? "PASS: " : "FAIL: ") + label);
        if (!ok) {
            System.exit(1);
        }
    }

    static boolean said(Key key) { return game.message != null && game.message.key == key; }
    static boolean tabs(Screen... wanted) { return game.tabs().equals(Arrays.asList(wanted)); }
    /** Each time a new game, or everything of the last one would still be there (G74). */
    static void join(Role role, int team) {
        code = "g" + ++games;
        scan(role, team, 1);
    }
    static void scan(Role role, int team, int leader) { game.scanned(new Ports.Code(CodeState.OK, role, team, HELP, code, leader)); }
    static int kept() { return game.toHandInAgain().stream().mapToInt(Game.Kept::tokens).sum(); }
    static void again() {
        for (Game.Kept last : game.toHandInAgain()) {
            game.handInAgain(last);
        }
    }
    static void to(long time) { now = time; game.tick(); }

    public static void main(String[] args) {
        game = open();
        expect("start: Join and Check", tabs(Screen.JOIN, Screen.CHECK) && game.screen() == Screen.JOIN);
        Card card = token(2);
        game.present(card);
        expect("G33 a card is only checked, and the app jumps to Check", game.screen() == Screen.CHECK
                && game.checked == What.TOKEN && card.written == 0 && game.takeChecked() == null);
        game.scanned(new Ports.Code(CodeState.OLD, Role.HUNTER, 1, HELP, code, 1));
        expect("G43 an old code is refused", said(Key.CODE_OLD) && game.role == Role.NONE);
        game.scanned(new Ports.Code(CodeState.WRONG, Role.HUNTER, 1, HELP, code, 1));
        expect("another code is refused", said(Key.CODE_WRONG));

        join(Role.HUNTER, 1);
        expect("G42 a hunter joins at once", game.role == Role.HUNTER && !game.busy && tabs(Screen.HUNT, Screen.CHECK)
                && game.screen() == Screen.HUNT);
        game.present(card);
        expect("nothing is captured before the start", said(Key.NOT_STARTED) && card.written == 0);
        to(game.startAt);
        game.present(card);
        expect("G34 on Hunt a token is captured", said(Key.CAPTURED) && game.message.team == 2 && game.held == 1);
        game.show(Screen.CHECK);
        card = token(3);
        game.present(card);
        expect("G34 on Check it is not", card.written == 0 && game.held == 1);
        expect("G36 but the app offers to", game.takeChecked() == Screen.HUNT && game.screen() == Screen.CHECK);
        game.show(Screen.HUNT);
        game.present(card);
        expect("G54 tokens of every other team", game.held == 2 && game.message.team == 3);
        game.present(token(1));
        expect("not of your own team", said(Key.OWN_TEAM) && game.held == 2);
        game.present(empty(2));
        expect("an empty card", said(Key.CARD_EMPTY));
        game.present(new Card(What.NOT_GAME, 0, Outcome.DONE));
        expect("not a game card", said(Key.NOT_GAME_CARD));
        game.present(new Card(What.TOKEN, 2, Outcome.HALF));
        expect("half taken", said(Key.HALF) && game.held == 2);
        expect("G18 that message stays, because a token can be lost", game.message.seconds() == 0);
        game.present(new Card(What.TOKEN, 2, Outcome.INVALID));
        expect("not valid", said(Key.INVALID_TOKEN) && game.held == 2);
        game.nfc = false;
        game.present(token(2));
        expect("NFC off", said(Key.NFC_OFF) && game.held == 2);
        game.nfc = true;

        hold = true;
        game.handInHeld();
        expect("G28 tabs are locked while handing in", game.busy && !game.show(Screen.CHECK));
        card = token(2);
        game.present(card);
        expect("G38 and cards are ignored", card.written == 0 && game.screen() == Screen.HUNT);
        waiting.done();
        hold = false;
        expect("handed in", said(Key.HANDED_IN) && game.held == 0 && game.handedIn == 2 && !game.busy);
        game.present(token(2));
        answers = false;
        game.handInHeld();
        expect("no answer: the token stays", said(Key.NO_ANSWER) && game.held == 1);
        answers = true;
        hold = true;
        game.handInHeld();
        game.stopTalking();
        waiting.done();
        hold = false;
        expect("a late answer after Stop changes nothing", game.held == 1 && game.handedIn == 2);
        game = open();
        expect("opening the app again goes back to the game", game.role == Role.HUNTER && game.held == 1
                && game.screen() == Screen.HUNT);
        long start = game.startAt;
        scan(Role.HUNTER, 1, 2);
        expect("G47 after a new leader everything can be handed in again", game.held == 3 && game.startAt == start);
        to(game.endAt - 10 * 60_000);
        expect("warning at 10 minutes", said(Key.TEN_MINUTES));
        to(game.endAt - 60_000);
        expect("warning at 1 minute", said(Key.ONE_MINUTE));
        to(game.endAt);
        expect("over", said(Key.OVER) && game.phase() == Game.Phase.OVER);
        card = token(2);
        game.present(card);
        expect("nothing is captured after the end", card.written == 0 && game.held == 3);
        to(game.endAt + 3_600_000);
        expect("a phone with tokens doesn't leave by itself", game.role == Role.HUNTER);
        game.handInHeld();
        to(game.endAt + 3_601_000);
        expect("handing in still works, and then it leaves", game.role == Role.NONE);

        join(Role.LEADER, 4);
        expect("G82 a leader says what kind of team it is before joining", game.question == Game.Question.KIND && game.role == Role.NONE);
        game.joinAs(Kind.HUNTED);
        expect("hunted: Hand out", tabs(Screen.HAND_OUT, Screen.TEAM, Screen.CHECK));
        game.addingCards = true;
        game.present(empty(4));
        expect("adding a card to the team", game.myCards == 1 && game.screen() == Screen.TEAM);
        game.show(Screen.HAND_OUT);
        game.present(empty(4));
        expect("no loading before the start", said(Key.NOT_STARTED) && game.handedOut == 0);
        to(game.startAt);
        game.present(empty(4));
        expect("G52 not until the leader starts", game.handedOut == 0);
        game.start();
        game.present(empty(4));
        expect("G51 an empty card is loaded", said(Key.LOADED) && game.handedOut == 1);
        game.present(token(4));
        expect("not twice", said(Key.ALREADY_LOADED) && game.handedOut == 1);
        game.present(empty(5));
        expect("not a card of another team", said(Key.OTHER_TEAM) && game.handedOut == 1);
        game.limit = 1;
        game.present(empty(4));
        expect("not more than the limit", said(Key.NONE_LEFT) && game.handedOut == 1);

        game.leave();
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        expect("hunters, before the start", tabs(Screen.TEAM, Screen.CHECK));
        game.setAlsoHunts(true);
        to(game.startAt);
        expect("G39 a leader who also hunts", tabs(Screen.RECEIVE, Screen.HUNT, Screen.TEAM, Screen.CHECK));
        game.show(Screen.RECEIVE);
        game.bluetooth = false;
        game.hunterHandsIn(2);
        expect("nothing comes in with Bluetooth off", game.received == 0);
        game.bluetooth = true;
        game.hunterHandsIn(2);
        expect("G53 tokens come in, and the score is sent", game.received == 2 && score == 2);
        card = token(2);
        game.present(card);
        expect("a card on the leader's Receive is only checked", card.written == 0 && game.screen() == Screen.CHECK);
        game.show(Screen.HUNT);
        game.present(token(2));
        game.handInHeld();
        expect("the leader's own tokens count too", game.received == 3 && score == 3 && game.held == 0);

        game.leave();
        join(Role.RECEIVER, 2);
        to(game.startAt);
        game.present(token(3));
        expect("a receiver takes only the own team's tokens", said(Key.OTHER_TEAM) && game.received == 0);
        game.present(token(2));
        expect("delivered", said(Key.DELIVERED) && game.received == 1);

        game.leave();
        game.createGame();
        expect("Game Master: Game, Cards, Teams, Check", tabs(Screen.GAME, Screen.CARDS, Screen.TEAMS, Screen.CHECK));
        game.show(Screen.CARDS);
        game.present(empty(0));
        expect("preparing cards", game.prepared == 1);
        game.setTeamCount(9);
        expect("G14 at most 7 teams", game.teamCount == 7);
        game.setTeamCount(4);
        game.nextAnimal(1);
        expect("G15 no two teams have the same animal", game.teams[1].animal >= Game.MAX_TEAMS);
        game.ready();
        card = token(1);
        game.present(card);
        expect("G33 a card on Teams jumps to Check", card.written == 0 && game.screen() == Screen.CHECK);
        game.lead(1);
        expect("the Game Master also leads a team", game.leads() && game.countJoined() == 1
                && tabs(Screen.GAME, Screen.CARDS, Screen.TEAMS, Screen.TEAM, Screen.CHECK));
        game.lead(2);
        expect("but only one", game.team == 1 && !game.teams[2].joined);
        game.chooseKind(Kind.HUNTERS);
        expect("and the team list knows its kind", game.teams[1].kind == Kind.HUNTERS);
        game = open();
        expect("also after opening the app again", game.leads() && game.kind == Kind.HUNTERS);
        for (int i = 2; i <= 4; i++) {
            game.teamJoins(i);
        }
        expect("the kind of a team is unknown until its leader's phone tells it", game.teams[2].kind == Kind.UNDECIDED);
        game.teamTells(2, Kind.HUNTED);
        game.teamTells(3, Kind.HUNTERS);
        game.teamTells(4, Kind.HUNTED);
        expect("all joined, both kinds", game.countJoined() == 4 && !game.oneKind());
        to(game.startAt);
        game.hunterHandsIn(14);
        expect("hunters hand in to the Game Master as their leader", game.received == 14 && !game.teams[1].handedIn());
        to(game.endAt);
        expect("Result only after the end", tabs(Screen.GAME, Screen.CARDS, Screen.TEAMS, Screen.RESULT, Screen.RECEIVE,
                Screen.TEAM, Screen.CHECK));
        game.handInReceived();
        expect("the own team counts without sending anything", game.teams[1].handedIn() && game.teams[1].tokens == 14);
        game.setMasterReceiving(true);
        int[] tokens = {0, 14, 9, 14, 20};
        for (int i = 2; i <= 4; i++) {
            game.teamHandsIn(i, i == 3 ? Kind.HUNTERS : Kind.HUNTED, tokens[i], 1, 1);
        }
        expect("G48 two rankings and totals", game.complete() && game.total(Kind.HUNTERS) == 28
                && game.total(Kind.HUNTED) == 29 && game.ranking(Kind.HUNTED).get(0).team == 4);
        expect("equal teams share a place", game.ranking(Kind.HUNTERS).get(1).place == 1);
        huntingMode();
        copies();
        lostAndFound();
        onlineHelp();
        newLeader();
        afterTheGame();
        otherPhones();
        kinds();
        reviewed();
        movements();
        countdown();
        exceptions();
        masterTeams();
        reusedAndLost();
        joiningAgain();
        ownTeam();
        oldSave();
        System.out.println("ALL PASSED");
    }

    static void huntingMode() {
        game.leave();
        join(Role.HUNTER, 1);
        game.setDimmed(true);
        expect("G55 no hunting mode before the start", !game.dimmed());
        to(game.startAt);
        game.setDimmed(true);
        expect("G55 a hunter switches on hunting mode", game.dimmed() && game.message == null);
        game.present(token(2));
        expect("G57 capturing goes on as on Hunt", game.held == 1 && game.dimmed() && game.screen() == Screen.HUNT);
        game.present(new Card(What.TOKEN, 2, Outcome.HALF));
        expect("G58 a half taken card is remembered", game.halfOpen() && game.dimmed() && game.held == 1);
        Card other = token(3);
        other.id = "b";
        game.present(other);
        expect("G58 another card doesn't solve that", game.halfOpen() && game.held == 2);
        game.present(token(2));
        expect("G58 the same card does", !game.halfOpen() && game.held == 3);
        game.present(empty(2));
        game.setDimmed(false);
        expect("G56 the last warning is still there afterwards", !game.dimmed() && said(Key.CARD_EMPTY));
        game.setDimmed(true);
        game.show(Screen.CHECK);
        expect("G55 not on another screen", !game.dimmed());
        game.setDimmed(true);
        expect("G55 and it can't be switched on there", !game.dimmed());
        game.show(Screen.HUNT);
        game.setDimmed(true);
        to(game.endAt);
        expect("G59 it ends when the game is over", !game.dimmed() && said(Key.OVER));

        game.leave();
        join(Role.RECEIVER, 2);
        to(game.startAt);
        game.setDimmed(true);
        game.present(token(2));
        expect("G55 a receiver too", game.dimmed() && game.received == 1);
        game.leave();
        expect("leaving the game ends it", !game.dimmed());
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.show(Screen.HAND_OUT);
        game.setDimmed(true);
        expect("G55 not before handing out has started", !game.dimmed());
        game.start();
        game.setDimmed(true);
        game.present(empty(2));
        expect("G55 a leader who hands out too, also after an early start", game.dimmed() && game.handedOut == 1);
        game.leave();
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        to(game.startAt);
        game.show(Screen.RECEIVE);
        game.setDimmed(true);
        expect("G55 not for a leader of hunters, whose Receive uses no cards", !game.dimmed());
    }

    static void copies() {
        game.leave();
        Card card = copy(2);
        game.present(card);
        expect("G61 before joining, a copy can't be told from a token", game.checked == What.TOKEN && game.checkedTeam == 2);
        join(Role.HUNTER, 1);
        to(game.startAt);
        game.present(card);
        expect("G60 nothing is taken from a copy", said(Key.COPIED) && game.held == 0 && card.written == 0);
        game.present(new Card(What.OTHER_GAME, 0, Outcome.DONE));
        expect("a card of another game", said(Key.OTHER_GAME) && game.held == 0);
        game.show(Screen.CHECK);
        game.present(card);
        expect("G61 after joining, Check shows a copy", game.checked == What.COPY && game.checkedTeam == 0 && game.takeChecked() == null);
        game.leave();
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.addingCards = true;
        game.present(card);
        expect("G60 a copy can't be added to a team", said(Key.COPIED) && game.myCards == 0);
        game.show(Screen.HAND_OUT);
        game.start();
        game.present(card);
        expect("G60 or loaded", said(Key.COPIED) && game.handedOut == 0 && card.written == 0);

        game.leave();
        game.createGame();
        game.ready();
        game.show(Screen.CARDS);
        game.present(card);
        expect("G60 or prepared", said(Key.COPY_RESTORE_FIRST) && card.written == 0);
        game.setCardMode(Game.CardMode.RESTORE);
        game.present(token(2));
        game.present(token(3));
        expect("G60 before the game, a whole stack is restored without asking", game.restored == 2 && !game.clearing()
                && game.cardMode == Game.CardMode.RESTORE);
        to(game.startAt);
        game.present(card);
        expect("G60 the Game Master clears a copy during the game, without a question", said(Key.COPY_CLEARED) && card.written == 1);
        expect("G60 and then it is back on Prepare", game.cardMode == Game.CardMode.PREPARE);
        game.setCardMode(Game.CardMode.RESTORE);
        card = token(3);
        game.present(card);
        expect("G60 a real token asks first", game.clearing() && !game.clearingSure && game.clearingTeam == 3 && card.written == 0);
        game.present(card);
        expect("G60 holding it again is no answer", card.written == 0);
        game.clearAnyway(false);
        expect("G60 no: nothing happens", !game.clearing() && card.written == 0);
        game.present(card);
        game.clearAnyway(true);
        Card other = token(3);
        other.id = "b";
        game.present(other);
        expect("G60 yes counts for that card only", other.written == 0 && game.clearing() && !game.clearingSure);
        game.present(card);
        game.clearAnyway(true);
        game.present(card);
        expect("G60 yes, and the same card again: cleared", card.written == 1 && said(Key.CARD_RESTORED) && !game.clearing()
                && game.cardMode == Game.CardMode.PREPARE);
        game.setCardMode(Game.CardMode.RESTORE);
        card = new Card(What.OTHER_GAME, 0, Outcome.DONE);
        game.present(card);
        expect("a card of another game can't be cleared", said(Key.OTHER_GAME) && card.written == 0);
    }

    static void lostAndFound() {
        String end = "x".repeat(24);
        expect("G62 what is no web address is refused", game.setLink("http://example.org") == Link.Problem.NOT_HTTPS
                && game.setLink("example") == Link.Problem.NOT_WEB && game.setLink("exa mple.org") == Link.Problem.NOT_WEB
                && game.setLink("https://ex\u00e4mple.org") == Link.Problem.NOT_WEB && game.setLink("a..b") == Link.Problem.NOT_WEB
                && game.link.isEmpty());
        expect("G62 36 characters fit, 37 don't", game.setLink("example.org/" + end) == Link.Problem.NONE && Link.left(game.link) == 0
                && game.setLink("example.org/x" + end) == Link.Problem.TOO_LONG && game.link.endsWith("/" + end));
        expect("G62 www. takes no room", Link.left("www.example.org") == Link.ROOM - 11);
        game.setLink(" example.org/ctf ");
        game.setCardMode(Game.CardMode.PREPARE);
        Card card = new Card(What.NOT_GAME, 0, Outcome.DONE);
        game.present(card);
        expect("G63 it is written on a card that is prepared", card.link.equals("https://example.org/ctf"));
        game.setLink("example.org/new");
        expect("G63 cards that were prepared earlier keep the old one", card.link.equals("https://example.org/ctf"));
        game.present(card);
        expect("G63 until they are prepared again", card.link.equals("https://example.org/new"));
        game.leave();
        game = open();
        expect("G62 it is kept for the next game", game.link.equals("https://example.org/new"));
        saved = String.join(" ", Arrays.copyOf(saved.split(" "), 30));  // that one had no addresses at the end
        game = open();
        expect("a game saved by the previous version still opens", game.link.isEmpty() && game.role == Role.NONE);
        game.setLink("");
        expect("G62 no link is allowed", game.link.isEmpty());
    }

    static void onlineHelp() {
        game.leave();
        game.setLink("example.org/mine");
        expect("G64 no online help without a game", game.gameLink().isEmpty());
        for (Role role : new Role[]{Role.HUNTER, Role.RECEIVER, Role.LEADER}) {
            game.leave();
            join(role, 1);
            game.joinAs(Kind.HUNTED);  // only a leader is asked
            expect("G64 the address comes with the code: " + role, game.gameLink().equals(HELP));
        }
        game = open();
        expect("G64 also after opening the app again", game.gameLink().equals(HELP));
        expect("G64 and a player's phone keeps its own address apart", game.link.equals("https://example.org/mine"));
        for (String bad : new String[]{"http://example.org", "tel:123", "javascript:alert(1)", "intent://x.y#Intent;end", ""}) {
            game.leave();
            game.scanned(new Ports.Code(CodeState.OK, Role.HUNTER, 1, bad, "bad", 1));
            if (!game.gameLink().isEmpty()) {
                expect("G64 refused in a code: " + bad, false);
            }
        }
        expect("G64 a code can't lead to anything but an https page", game.role == Role.HUNTER);
        game.leave();
        join(Role.HUNTER, 1);
        game.leave();
        expect("G64 forgotten after the game", game.gameLink().isEmpty());
        game.createGame();
        expect("G64 the Game Master uses the own address", game.gameLink().equals("https://example.org/mine"));
    }

    /** A hunter with 1 token, and 2 that were handed in. */
    static void hunter() {
        game = open();
        game.leave();
        join(Role.HUNTER, 1);
        to(game.startAt);
        game.present(token(2));
        game.present(token(3));
        game.handInHeld();
        game.present(token(2));
        expect("(a hunter who handed in)", game.held == 1 && game.handedIn == 2 && sentTo == 1);
    }

    static void newLeader() {
        hunter();
        scan(Role.HUNTER, 1, 1);
        expect("G71 the same leader: nothing changes", said(Key.SAME_LEADER) && game.held == 1 && game.handedIn == 2);
        scan(Role.HUNTER, 1, 3);
        expect("G71 a new leader: all tokens must be handed in again", said(Key.NEW_LEADER) && game.held == 3 && game.handedIn == 0
                && game.leader == 3);
        game.handInHeld();
        scan(Role.HUNTER, 1, 2);
        expect("G71 a lower number asks first", game.question == Game.Question.OLD_LEADER && game.leader == 3 && game.held == 0);
        game.answer(false);
        expect("G71 no: nothing changes", game.question == Game.Question.NONE && game.leader == 3 && game.handedIn == 3);
        game.answer(true);
        expect("G71 an answer without a question does nothing", game.leader == 3);
        scan(Role.HUNTER, 1, 2);
        game.answer(true);
        expect("G71 yes: that leader, and nothing is lost", game.leader == 2 && game.held == 3 && game.role == Role.HUNTER);
        long start = game.startAt, end = game.endAt;
        game = open();
        expect("G71 also after opening the app again", game.leader == 2 && game.held == 3 && game.startAt == start && game.endAt == end);

        scan(Role.HUNTER, 3, 1);
        expect("G71 another team asks to leave first", game.question == Game.Question.OTHER_GAME && game.team == 1 && game.held == 3);
        game.answer(false);
        scan(Role.RECEIVER, 1, 2);
        expect("G71 another role too", game.question == Game.Question.OTHER_GAME && game.role == Role.HUNTER);
        game.answer(false);
        String mine = code;
        code = "other";
        scan(Role.HUNTER, 1, 2);
        expect("G71 another game too", game.question == Game.Question.OTHER_GAME && game.held == 3);
        game.answer(true);
        expect("G71 yes: this phone is in the other game, without the tokens", game.role == Role.HUNTER && game.held == 0
                && said(Key.JOINED_HUNTER));
        code = mine;
        scan(Role.HUNTER, 1, 2);
        game.scanned(new Ports.Code(CodeState.OLD, Role.HUNTER, 1, HELP, code, 2));
        expect("G71 a code that is too old takes the question away", game.question == Game.Question.NONE);

        game.leave();
        join(Role.RECEIVER, 2);
        to(game.startAt);
        game.present(token(2));
        to(game.endAt);
        game.handInReceived();
        expect("G73 a receiver hands in to the Game Master", sentTo == 0 && sent == 1 && game.toDo() == 0);
        scan(Role.RECEIVER, 2, 2);
        expect("G73 a new leader changes nothing for a receiver", said(Key.NEW_LEADER) && game.received == 1 && game.toDo() == 0);

        hunter();
        answers = false;
        game.handInHeld();
        expect("G72 no answer once", said(Key.NO_ANSWER));
        game.handInHeld();
        expect("G72 no answer twice: maybe a new leader", said(Key.NO_ANSWER_AGAIN) && game.held == 1);
        answers = true;
        game.handInHeld();
        game.present(token(2));
        answers = false;
        game.handInHeld();
        expect("G72 only twice in a row", said(Key.NO_ANSWER));
        answers = true;
        refuse = true;
        game.handInHeld();
        expect("G72 refused: the tokens stay", said(Key.REFUSED) && game.held == 1 && !game.busy);
        refuse = false;
    }

    static void afterTheGame() {
        hunter();
        game.present(new Card(What.TOKEN, 2, Outcome.HALF));
        expect("a half taken card is counted in the warning before leaving", game.cardsToTapAgain() == 1 && game.toDo() == 1);
        long end = game.endAt;
        game.leave();
        expect("G74 after leaving, all tokens are still there", game.role == Role.NONE && kept() == 3 && game.startAt == 0);
        game = open();
        expect("G74 also after opening the app again", kept() == 3);
        refuse = true;
        again();
        expect("G74 refused: they stay", said(Key.REFUSED) && kept() == 3 && !game.replaced);
        refuse = false;
        sentTo = -1;
        again();
        expect("G74 hand in again, to the same leader", said(Key.HANDED_IN) && sentTo == 1 && sent == 3 && game.role == Role.NONE);
        scan(Role.HUNTER, 1, 1);
        expect("G74 a code of the same leader brings them back, as handed in", game.held == 0 && game.handedIn == 3 && game.endAt == end);
        game.leave();
        scan(Role.HUNTER, 1, 2);
        expect("G74 and a code of a new leader, to hand in", game.held == 3 && game.handedIn == 0 && kept() == 0);
        game.leave();
        to(end + 24 * 3_600_000L - 1);
        expect("G74 they stay for a day", kept() == 3);
        to(end + 24 * 3_600_000L);
        expect("G74 and not longer", kept() == 0);
        again();
        expect("G74 then nothing can be handed in", !game.busy && sent == 3);

        hunter();
        game.leave();
        join(Role.HUNTER, 1);
        game.leave();
        expect("G74 another game ends it", kept() == 0);
        hunter();
        game.leave();
        game.createGame();
        game.leave();
        expect("G74 and so does creating a game", kept() == 0);

        join(Role.RECEIVER, 2);
        to(game.startAt);
        game.present(token(2));
        to(game.endAt);
        game.handInReceived();
        to(game.endAt + 5 * 60_000);
        expect("G74 the phone left by itself, and keeps them", game.role == Role.NONE && kept() == 1);
        sentTo = -1;
        again();
        expect("G74 a receiver hands in to the Game Master again", sentTo == 0 && sent == 1);
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.leave();
        expect("G74 a leader of a hunted team has nothing to hand in", kept() == 0);
    }

    static void otherPhones() {
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTED);
        expect("G82 the phone tells it while joining", told == Kind.HUNTED && game.told && !game.canTell());
        game.chooseKind(Kind.HUNTERS);
        hold = true;
        game.tellMaster();
        waiting.asks();
        expect("G79 the app says that a window is coming", game.busy && game.asking);
        waiting.cancelled();
        expect("G79 Cancel: nothing is sent, and it can be done again", !game.busy && !game.asking && game.message == null && game.canTell());
        Ports.Answer old = waiting;
        game.tellMaster();
        old.done();
        expect("a late answer doesn't count for the next exchange", game.busy && !game.told);
        waiting.asks();
        waiting.chosen();
        expect("G79 after OK the phones exchange", game.busy && !game.asking);
        waiting.done();
        hold = false;
        expect("the Game Master knows the kind", told == Kind.HUNTERS && said(Key.KIND_TOLD) && !game.canTell());
        game = open();
        expect("also after opening the app again", !game.canTell() && game.told);
        game.chooseKind(Kind.HUNTED);
        expect("another kind must be told again", game.canTell());
        game.chooseKind(Kind.HUNTERS);
        to(game.startAt);
        game.hunterHandsIn(4);
        refuse = true;
        game.tellMaster();
        expect("G47 a replaced leader hears it", said(Key.REPLACED) && game.replaced && !game.canTell() && game.toDo() == 0);
        game.hunterHandsIn(4);
        expect("G47 and receives nothing more", game.received == 4);
        game = open();
        expect("G47 also after opening the app again", game.replaced);
        scan(Role.LEADER, 1, 1);
        expect("G47 the old code doesn't help", said(Key.REPLACED));
        scan(Role.LEADER, 1, 2);
        expect("a code that was used is refused, and nothing changes", said(Key.CODE_USED) && game.leader == 1 && game.received == 4);
        refuse = false;
        scan(Role.LEADER, 1, 2);
        expect("G47 with a new code this phone leads again, and says what the team must do", said(Key.LEADER_REPLACED) && !game.replaced
                && game.leader == 2 && game.received == 4 && game.toDo() == 4);
        game.leave();
        refuse = true;
        join(Role.LEADER, 3);
        game.joinAs(Kind.HUNTERS);
        expect("a leader who is refused hasn't joined", said(Key.CODE_USED) && game.role == Role.NONE);
        refuse = false;
        join(Role.LEADER, 3);
        game.joinAs(Kind.HUNTERS);
        expect("the first leader gets no extra message", said(Key.JOINED_LEADER));
        game.leave();
    }

    static void leaderCode(int team, int leader, Kind kind) {
        game.scanned(new Ports.Code(CodeState.OK, Role.LEADER, team, HELP, code, leader, kind));
    }

    static boolean moves(Move move, String discs) {
        return game.message != null && game.message.move == move && game.message.discs.equals(discs);
    }

    /** What moves, and what of it (G84 to G87). */
    static void movements() {
        join(Role.HUNTER, 1);
        expect("joining fills the screen with the team's colour", moves(Move.JOIN, ""));
        scan(Role.HUNTER, 1, 2);
        expect("a new leader of the same team doesn't", said(Key.NEW_LEADER) && moves(Move.NONE, ""));
        to(game.startAt);
        game.show(Screen.HUNT);
        game.present(token(2));
        expect("G85 a captured token has the other team's colour", moves(Move.CARD_IN, "2"));
        game.present(empty(2));
        expect("G84 a warning doesn't move", moves(Move.NONE, ""));
        game.present(new Card(What.TOKEN, 4, Outcome.HALF));
        expect("half taken: the card keeps moving", moves(Move.SAME_CARD, "4"));
        game.present(empty(2));
        game.dismiss();
        expect("also when that message comes back", moves(Move.SAME_CARD, "4"));
        game.present(token(4));
        hold = true;
        game.handInHeld();
        expect("G87 looking for the other phone", game.busy && !game.linked);
        waiting.connected();
        expect("G87 connected, and nothing is handed in yet", game.busy && game.linked && game.held == 2 && game.message == null);
        Ports.Answer old = waiting;
        game.stopTalking();
        old.connected();
        expect("after Stop, a late answer changes nothing", !game.linked && !game.busy);
        hold = false;
        game.handInHeld();
        expect("handed in: one disc for each token, each with its team", moves(Move.PHONE_OUT, "24") && !game.linked);
        for (int i = 2; i < 8; i++) {
            game.present(token(i));
        }
        game = open();
        game.handInHeld();
        expect("at most five discs, also after opening the app again", game.message.number == 6 && moves(Move.PHONE_OUT, "34567"));
        game.leave();

        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        expect("joining as a leader fills the screen too", moves(Move.JOIN, ""));
        to(game.startAt);
        game.hunterHandsIn(3, "25");
        expect("received: a disc without an animal if the team isn't known", moves(Move.PHONE_IN, "025"));
        to(game.endAt);
        game.handInReceived();
        expect("and on to the Game Master", moves(Move.PHONE_OUT, "025"));
        game.leave();
        join(Role.RECEIVER, 2);
        to(game.startAt);
        game.show(Screen.RECEIVE);
        game.present(token(2));
        expect("G85 a delivered token has the own colour", moves(Move.CARD_IN, "2"));
        to(game.endAt);
        game.handInReceived();
        expect("and so it has when it is handed in", moves(Move.PHONE_OUT, "2"));
        game.leave();
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.start();
        game.show(Screen.HAND_OUT);
        game.present(empty(2));
        expect("a loaded token goes to the card", moves(Move.CARD_OUT, "2"));
        game.present(new Card(What.EMPTY, 2, Outcome.HALF));
        expect("half loaded: a card without a token", moves(Move.SAME_CARD, ""));
        game.leave();
    }

    static String seconds = "";
    static int starts;
    static boolean shows;

    /** As tick is called on the phone. */
    static void listen() {
        seconds = "";
        starts = 0;
        game.listen(new Game.Listener() {
            public void changed() { }
            public void message(Message message) { }
            public void ask(Game.Question question) { }
            public void second(int left) { seconds += left; }
            public boolean started() { starts++; return shows; }
        });
    }

    static void countTo(long time) {
        while (now < time) {
            to(Math.min(time, now + 250));
        }
    }

    /** The countdown to the start (G91 to G94). */
    static void countdown() {
        shows = true;
        join(Role.HUNTER, 1);
        game.show(Screen.HUNT);
        game.dismiss();
        listen();
        to(game.startAt - 10_001);
        expect("G92 not yet the last 10 seconds", game.countsDown() && game.lastSeconds() == 0);
        to(game.startAt - 10_000);
        expect("G92 10", game.lastSeconds() == 10);
        countTo(game.startAt - 1);
        expect("G92 down to 1, with a vibration at 3, 2 and 1", game.lastSeconds() == 1 && seconds.equals("321") && starts == 0);
        to(game.startAt);
        expect("G93 Start! on the screen, and no message over it", starts == 1 && game.message == null && !game.countsDown() && game.lastSeconds() == 0);
        expect("but it is in the list of events", game.events.get(0).message.key == Key.STARTED);
        game.present(token(2));
        expect("G93 cards work from 0", game.held == 1);
        game.leave();

        join(Role.HUNTER, 1);
        game.show(Screen.CHECK);
        listen();
        countTo(game.startAt);
        expect("G93 on another screen a message says it", starts == 0 && said(Key.STARTED) && seconds.equals("321"));
        game.leave();
        shows = false;
        join(Role.HUNTER, 1);
        game.show(Screen.HUNT);
        listen();
        countTo(game.startAt);
        expect("G93 and also if something covers the screen", starts == 1 && said(Key.STARTED));
        game.leave();
        shows = true;
        join(Role.HUNTER, 1);
        game.show(Screen.HUNT);
        listen();
        to(game.startAt + 5000);
        expect("G93 not if the clock is suddenly well past it", starts == 0 && seconds.isEmpty() && said(Key.STARTED));
        game.leave();

        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.show(Screen.TEAM);
        listen();
        countTo(game.startAt);
        expect("G93 a leader of a hunted team has to press Start", starts == 1 && game.screen() == Screen.HAND_OUT && !game.handingOut());
        game.leave();
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.start();
        listen();
        expect("G93 no countdown after an early start", !game.countsDown());
        countTo(game.startAt);
        expect("nor its vibrations", seconds.isEmpty() && starts == 0);
        game.leave();
        game.createGame();
        expect("nothing counts while making a game", !game.countsDown() && game.lastSeconds() == 0);
        game.ready();
        game.show(Screen.GAME);
        listen();
        countTo(game.startAt);
        expect("G91 the Game Master's Game screen counts down too", starts == 1 && seconds.equals("321"));
        game.leave();
        game.listen(null);
    }

    /** The exceptions to the movements and the countdown, which a review of 1 January 2027 found. */
    static void exceptions() {
        shows = true;
        game.createGame();
        game.ready();
        game.lead(2);
        game.chooseKind(Kind.HUNTED);
        game.moveEnd(-600);
        expect("a game of 10 minutes", game.endAt - game.startAt == 600_000);
        game.show(Screen.GAME);
        listen();
        countTo(game.startAt);
        expect("G93 it starts as any other game", starts == 1 && game.screen() == Screen.HAND_OUT && !said(Key.TEN_MINUTES));
        game.leave();
        game.createGame();
        game.ready();
        game.show(Screen.CARDS);
        game.present(new Card(What.EMPTY, 2, Outcome.HALF));
        expect("a card is half prepared", said(Key.HALF));
        game.show(Screen.GAME);
        listen();
        countTo(game.startAt);
        expect("G18 the start doesn't take that message away", starts == 0 && said(Key.STARTED) && game.askHalf());
        game.dismiss();
        expect("G18 it is there again after the one about the start", said(Key.HALF));
        game.leave();

        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.chooseKind(Kind.HUNTERS);
        game.chooseKind(Kind.HUNTED);
        refuse = true;
        game.tellMaster();
        refuse = false;
        listen();
        expect("G91 a replaced leader sees no countdown", game.replaced && !game.countsDown() && game.lastSeconds() == 0);
        countTo(game.startAt);
        expect("G93 and nothing to start", starts == 0 && seconds.isEmpty() && game.screen() != Screen.HAND_OUT && said(Key.STARTED));
        game.leave();
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.show(Screen.HAND_OUT);
        listen();
        countTo(game.startAt - 3000);
        game.present(empty(2));
        expect("too early", said(Key.NOT_STARTED));
        countTo(game.startAt);
        expect("G93 that doesn't cover the button Start", starts == 1 && game.message == null);
        game.leave();
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        listen();
        to(game.startAt + 3000);
        expect("G93 three seconds late: Start without the signal", starts == 0 && game.screen() == Screen.HAND_OUT);
        game.leave();
        join(Role.HUNTER, 1);
        game.show(Screen.HUNT);
        listen();
        to(game.startAt + 3000);
        expect("G93 and for a hunter only the message", starts == 0 && said(Key.STARTED));
        game.leave();

        join(Role.RECEIVER, 2);
        game.show(Screen.RECEIVE);
        listen();
        to(game.startAt - 5000);
        expect("G91 a receiver sees the countdown", game.countsDown() && game.lastSeconds() == 5);
        countTo(game.startAt);
        expect("G93 and Start!", starts == 1 && seconds.equals("321") && game.message == null);
        game.leave();
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        listen();
        countTo(game.startAt);
        expect("G93 a leader of hunters, who has no Receive tab before the start, gets the message", starts == 0 && said(Key.STARTED));
        game.leave();
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        game.chooseKind(Kind.HUNTED);
        game.chooseKind(Kind.HUNTERS);
        game.alsoHunts = true;
        game.show(Screen.HUNT);
        hold = true;
        game.tellMaster();
        listen();
        countTo(game.startAt);
        expect("G93 nothing jumps over a talk with another phone", game.busy && starts == 0);
        hold = false;
        game.stopTalking();
        game.present(token(3));
        game.present(token(4));
        game.handInHeld();
        expect("the own catch of a leader changes the number, without another phone", moves(Move.NONE, "") && game.message.number(game));
        game = open();
        to(game.endAt);
        hold = true;
        game.handInReceived();
        game.hunterHandsIn(2, "56");
        waiting.done();
        hold = false;
        expect("G85 only the tokens that were sent go over, also after opening the app again", said(Key.HANDED_IN) && moves(Move.PHONE_OUT, "34"));
        expect("G86 and the number of received tokens stays", !game.message.number(game) && game.toDo() == 4);
        game.handInReceived();
        game.leave();
        again();
        expect("handing in again: nobody knows any more where they came from", moves(Move.PHONE_OUT, "0000"));

        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        to(game.startAt);
        game.show(Screen.RECEIVE);
        game.hunterHandsIn(3, "2 9");
        expect("G85 what another phone sends can't be trusted", moves(Move.PHONE_IN, "200") && game.message.number(game));
        game.hunterHandsIn(2, null);
        expect("G85 or can be missing", moves(Move.PHONE_IN, "00"));
        game.show(Screen.TEAM);
        expect("G86 on another screen no number changes", !game.message.number(game));
        game = open();
        expect("and what was saved can be read", game.role == Role.LEADER && game.received == 5);
        game.leave();

        join(Role.HUNTER, 1);
        to(game.startAt);
        game.show(Screen.HUNT);
        game.present(token(2));
        game.present(new Card(What.TOKEN, 4, Outcome.HALF) {
            public What look() { return written > 0 ? What.NOT_GAME : What.TOKEN; }
        });
        expect("half taken: what was on the card before it went away", moves(Move.SAME_CARD, "4"));
        Game before = game;
        game = open();
        game.goOnFrom(before);
        expect("G18 in another theme that card still moves", moves(Move.SAME_CARD, "4") && game.askHalf());
        hold = true;
        game.handInHeld();
        Ports.Answer old = waiting;
        game.stopTalking();
        expect("G18 after Stop it is asked for again", said(Key.HALF) && moves(Move.SAME_CARD, "4"));
        game.handInHeld();
        old.connected();
        expect("G87 a late answer doesn't connect the next exchange", game.busy && !game.linked);
        waiting.asks();
        waiting.connected();
        expect("G87 connected, so the window of Android is gone", game.linked && !game.asking);
        waiting.cancelled();
        expect("G18 and after Cancel", said(Key.HALF));
        hold = false;
        game.dismiss();
        before = game;
        game = open();
        game.goOnFrom(before);
        game.show(Screen.HUNT);
        game.setDimmed(true);
        game.setDimmed(false);
        expect("G18 tapped away stays so in another theme", game.message == null && game.halfOpen() && !game.askHalf());
        game.leave();
        game.listen(null);
    }

    /** What the reviews of 1 January 2027 found. */
    static void reviewed() {
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        expect("G18 a success goes away after 4 seconds", game.message.seconds() == 4);
        to(game.startAt);
        leaderCode(1, 2, Kind.HUNTERS);
        game.hunterHandsIn(3);
        game.joinAs(Kind.HUNTED);
        expect("G82 a token that came in during the question shows the kind", game.kind == Kind.HUNTERS && told == Kind.HUNTERS && game.toDo() == 3);
        game.handInReceived();
        leaderCode(1, 3, Kind.HUNTERS);
        expect("a new leader hands in everything again", !game.handedInAll && game.toDo() == 3);
        game.leave();
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTERS);
        to(game.startAt);
        leaderCode(2, 2, Kind.HUNTERS);
        hold = true;
        game.joinAs(Kind.HUNTED);
        game.hunterHandsIn(2);
        waiting.done();
        hold = false;
        expect("G82 and so does one while the phones connect", game.kind == Kind.HUNTERS && game.toDo() == 2 && game.canTell());
        game.leave();

        join(Role.LEADER, 2);
        hold = true;
        game.joinAs(Kind.HUNTED);
        waiting.notTold();
        hold = false;
        expect("G82 joined, but the kind wasn't told: it can be told again", game.role == Role.LEADER && game.kind == Kind.HUNTED && game.canTell());
        game.tellMaster();
        game.start();
        game.chooseKind(Kind.HUNTERS);
        expect("G82 no change after an early start", game.now() < game.startAt && !game.canChangeKind() && game.kind == Kind.HUNTED);
        scan(Role.LEADER, 3, 1);
        expect("G71 first the question about leaving", game.question == Game.Question.OTHER_GAME);
        game.answer(true);
        expect("G82 and then the one about the kind", game.question == Game.Question.KIND && game.team == 2);
        game.answer(false);
        expect("G82 Cancel: still in the old team", game.role == Role.LEADER && game.team == 2);
        game.leave();

        // as an older version saved it, without the name of the game
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        to(game.startAt);
        game.hunterHandsIn(4);
        saved = saved.replaceAll("," + code + ",[0-9]*,[0-9]*$", ",");
        expect("(that name is really gone)", !saved.contains(code));
        game = open();
        leaderCode(1, 2, Kind.HUNTERS);
        expect("tokens of an older version stay with a new leader", game.leader == 2 && game.received == 4);
        game.leave();

        join(Role.HUNTER, 1);
        to(game.startAt);
        game.show(Screen.HUNT);
        game.present(new Card(What.TOKEN, 2, Outcome.HALF));
        scan(Role.HUNTER, 1, 1);
        expect("another message comes over it", said(Key.SAME_LEADER) && game.halfOpen());
        Game before = game;
        game = open();
        game.goOnFrom(before);
        game.setDimmed(false);  // as the screen does when it is built again
        expect("G18 a message goes on with another theme or language", said(Key.SAME_LEADER) && game.halfOpen());
        game.dismiss();
        expect("G18 then the same card is asked for again", said(Key.HALF));
        game.show(Screen.HUNT);
        game.setDimmed(true);
        game.setDimmed(false);
        expect("G18 it comes back after hunting mode if it wasn't tapped away", said(Key.HALF));
        game.dismiss();
        expect("G18 and a tap closes it", game.message == null && game.halfOpen());
        game.setDimmed(true);
        game.setDimmed(false);
        expect("G18 after that, hunting mode doesn't bring it back", game.message == null);
        scan(Role.HUNTER, 1, 1);
        game.dismiss();
        expect("G18 and nor does another message", game.message == null && game.halfOpen());
        game.show(Screen.HUNT);
        game.present(new Card(What.TOKEN, 2, Outcome.HALF));
        expect("G18 but the next half taken card is asked for", said(Key.HALF) && game.askHalf());
        game.leave();

        game.createGame();
        game.setTeamCount(4);
        game.nextKind(1);
        game.nextKind(2);
        game.nextKind(4);
        game.ready();
        game.teamJoins(1);
        game = open();
        expect("G83 not confirmed, also after opening the app again", game.teams[1].notConfirmed());
        game.lead(2);
        expect("G83 the Game Master's own choice needs no confirming", game.kind == Kind.HUNTED && !game.teams[2].notConfirmed());
        game.replaceLeader(2);
        game.lead(3);
        game.chooseKind(Kind.HUNTERS);
        expect("G83 nor does one on the Team screen", !game.teams[3].notConfirmed());
        game.replaceLeader(3);
        game.teamJoins(4);
        game.teamTells(4, Kind.HUNTERS);
        game.replaceLeader(4);
        game.lead(4);
        expect("G83 leading a team that was changed, the Game Master goes along", game.kind == Kind.HUNTERS && !game.teams[4].changed());
        to(game.endAt);
        game.setMasterReceiving(true);
        game.teamHandsIn(1, Kind.HUNTERS, 4, 1, 1);
        expect("G83 what a team hands in can show another kind too", game.teams[1].changed());
        game.teamTells(1, Kind.HUNTED);
        expect("G83 and says more than its leader", game.teams[1].kind == Kind.HUNTERS && said(Key.TEAM_KIND));
        game.leave();
    }

    /** The Game Master chooses hunted or hunters, and the leader can change it (G81 to G83). */
    static void kinds() {
        code = "g" + ++games;
        leaderCode(2, 1, Kind.HUNTED);
        expect("G82 the question has the choice of the Game Master", game.question == Game.Question.KIND && game.askedKind() == Kind.HUNTED
                && game.askedTeam() == 2);
        told = null;
        game.answer(false);
        game.joinAs(Kind.HUNTED);
        expect("G82 Cancel: not joined, and nothing is told", game.role == Role.NONE && told == null);
        leaderCode(2, 1, Kind.HUNTED);
        answers = false;
        game.joinAs(Kind.HUNTED);
        answers = true;
        expect("G82 no answer: not joined", said(Key.NO_ANSWER) && game.role == Role.NONE);
        leaderCode(2, 1, Kind.HUNTED);
        game.joinAs(Kind.HUNTERS);
        expect("G82 the leader says something else", game.kind == Kind.HUNTERS && told == Kind.HUNTERS && game.told && game.question == Game.Question.NONE);
        game.chooseKind(Kind.HUNTERS);
        expect("G82 the same kind again changes nothing", game.told);
        game.chooseKind(Kind.HUNTED);
        expect("G82 it can be changed until the start, and told again", game.kind == Kind.HUNTED && game.canChangeKind() && game.canTell());
        to(game.startAt);
        game.chooseKind(Kind.HUNTERS);
        expect("G82 but not after the start", game.kind == Kind.HUNTED && !game.canChangeKind() && said(Key.KIND_FIXED));
        game.tellMaster();
        expect("G82 a choice from before the start can still be told", told == Kind.HUNTED && game.told);
        leaderCode(2, 2, Kind.HUNTED);
        expect("G82 a new leader is asked too, also after the start", game.question == Game.Question.KIND && game.leader == 1);
        game.chooseKind(Kind.HUNTERS);
        game.joinAs(Kind.HUNTERS);
        expect("G82 and can choose once", game.leader == 2 && game.kind == Kind.HUNTERS && tabs(Screen.RECEIVE, Screen.TEAM, Screen.CHECK));
        game.hunterHandsIn(3);
        leaderCode(2, 3, Kind.HUNTED);
        expect("G82 tokens from hunters show the kind, so there is no question", game.question == Game.Question.NONE && game.leader == 3
                && game.kind == Kind.HUNTERS && game.received == 3);
        game.leave();
        leaderCode(3, 1, Kind.HUNTERS);
        scan(Role.HUNTER, 1, 1);
        game.joinAs(Kind.HUNTERS);
        expect("G82 another code ends the question", game.role == Role.HUNTER);
        game.leave();

        game.createGame();
        game.setTeamCount(4);
        game.nextKind(1);
        game.nextKind(2);
        game.nextKind(2);
        game.nextKind(4);
        game.nextKind(4);
        game.nextKind(4);
        expect("G81 hunted, hunters, or the leader decides", game.teams[1].set == Kind.HUNTED && game.teams[2].set == Kind.HUNTERS
                && game.teams[3].set == Kind.UNDECIDED && game.teams[4].set == Kind.UNDECIDED);
        game.ready();
        game.nextKind(1);
        expect("G81 only while making the game", game.teams[1].set == Kind.HUNTED && game.teams[1].kind == Kind.HUNTED);
        expect("a team that hasn't joined is not in the result", game.ranking(Kind.HUNTED).isEmpty() && !game.teams[1].notConfirmed());
        game.teamJoins(1);
        expect("G83 joined, but not confirmed", game.teams[1].notConfirmed() && !game.teams[1].changed());
        game.teamTells(1, Kind.HUNTED);
        expect("G83 the leader agrees", !game.teams[1].notConfirmed() && !game.teams[1].changed() && said(Key.TEAM_KIND));
        game.teamJoins(2);
        game.teamTells(2, Kind.HUNTED);
        expect("G18 a warning goes away later than a success", game.message.seconds() == 10);
        expect("G83 the leader changed it", game.teams[2].changed() && game.teams[2].kind == Kind.HUNTED && said(Key.TEAM_NOW_HUNTED));
        game = open();
        expect("G83 also after opening the app again", game.teams[2].changed() && game.teams[2].told && game.teams[1].set == Kind.HUNTED);
        game.teamTells(2, Kind.HUNTERS);
        expect("G83 and changed it back", !game.teams[2].changed() && said(Key.TEAM_KIND));
        game.teamJoins(3);
        game.teamTells(3, Kind.HUNTERS);
        expect("G83 a team that was left to its leader is not changed", !game.teams[3].changed() && said(Key.TEAM_KIND));
        game.replaceLeader(1);
        game.lead(1);
        expect("G82 the Game Master isn't asked for the own team", game.kind == Kind.HUNTED && !game.teams[1].notConfirmed());
        game.chooseKind(Kind.HUNTERS);
        expect("and can change it", game.teams[1].kind == Kind.HUNTERS && !game.teams[1].changed());
        to(game.startAt);
        game.chooseKind(Kind.HUNTED);
        expect("but not after the start", game.kind == Kind.HUNTERS && game.teams[1].kind == Kind.HUNTERS);
        game.leave();
        // as the version before this one saved a team
        game.createGame();
        game.ready();
        game.teamJoins(1);
        game.teamTells(1, Kind.HUNTED);
        saved = saved.replaceAll(",(UNDECIDED|HUNTED|HUNTERS),(true|false)(?= )", "");
        game = open();
        expect("a game of the previous version goes on", game.role == Role.MASTER && game.teams[1].kind == Kind.HUNTED
                && !game.teams[1].notConfirmed() && !game.teams[1].changed());
        game.leave();
    }

    static void masterTeams() {
        game.createGame();
        game.setTeamCount(4);
        game.ready();
        for (int i = 1; i <= 3; i++) {
            game.teamJoins(i);
        }
        game.teamTells(1, Kind.HUNTERS);
        expect("no warning about one kind while a team is unknown", !game.oneKind());
        game.teamTells(2, Kind.HUNTERS);
        game.teamTells(3, Kind.HUNTERS);
        expect("but there is when all are known", game.oneKind());
        game.teamTells(4, Kind.HUNTED);
        expect("a team that hasn't joined can't tell", game.teams[4].kind == Kind.UNDECIDED);
        game.teamJoins(4);
        scan(Role.HUNTER, 1, 1);
        expect("G70 a Game Master scans no code", game.role == Role.MASTER && game.question == Game.Question.NONE);
        to(game.endAt);
        game.teamHandsIn(1, Kind.HUNTERS, 5, 1, 1);
        expect("nothing comes in when not receiving", game.teams[1].phones == 0);
        game.setMasterReceiving(true);
        game.teamHandsIn(1, Kind.HUNTERS, 5, 2, 1);
        expect("G75 one phone of a team is halfway", !game.teams[1].handedIn() && game.canClose(1) && game.teams[1].tokens == 5);
        expect("G75 a team that sent nothing can be closed too", game.canClose(2));
        game.closeTeam(1);
        expect("G75 closing keeps what was received", game.teams[1].handedIn() && game.teams[1].tokens == 5 && !game.canClose(1));
        game = open();
        expect("G75 also after opening the app again", game.teams[1].closed && game.teams[1].phones == 2);
        game.setMasterReceiving(true);
        game.teamHandsIn(1, Kind.HUNTERS, 6, 2, 1);
        expect("G75 a phone that goes on opens it again", !game.teams[1].handedIn() && game.teams[1].tokens == 6);
        game.closeTeam(1);
        game.replaceLeader(1);
        expect("G75 and so does a new leader", !game.teams[1].handedIn() && !game.teams[1].joined);
        expect("a team without its leader stays in the result", game.ranking(Kind.HUNTERS).get(0).team == 1 && !game.complete());
        expect("a team of an unknown kind is named apart", game.unknownTeams().equals(Arrays.asList(4)) && game.ranking(Kind.HUNTED).isEmpty());
        game.teamHandsIn(4, Kind.HUNTED, 0, 1, 1);
        expect("until it hands in, also without tokens", game.unknownTeams().isEmpty() && game.ranking(Kind.HUNTED).size() == 1);
        game.leave();
    }

    static void reusedAndLost() {
        Card card = new Card(What.REUSED, 0, Outcome.DONE);
        game.present(card);
        expect("G76 for others it is no game card", game.checked == What.NOT_GAME);
        game.createGame();
        game.cardsOut = 0;
        game.show(Screen.CARDS);
        game.present(new Card(What.NOT_GAME, 0, Outcome.DONE));
        game.present(new Card(What.NOT_GAME, 0, Outcome.DONE));
        game.present(empty(0));
        expect("G77 cards that are out; preparing one again doesn't count", game.cardsOut == 2 && game.prepared == 3);
        for (Game.CardMode mode : Game.CardMode.values()) {
            game.setCardMode(mode);
            card = new Card(What.REUSED, 0, Outcome.DONE);
            game.present(card);
            game.present(card);
            expect("G76 asks first: " + mode, game.clearing() && game.overwriting && card.written == 0);
            game.clearAnyway(true);
            Card other = new Card(What.REUSED, 0, Outcome.DONE);
            other.id = "b";
            game.present(other);
            expect("G76 yes counts for that card only: " + mode, other.written == 0 && !game.clearingSure);
            game.present(card);
            game.clearAnyway(true);
            game.present(card);
            expect("G76 yes, and the same card again: " + mode, card.written == 1 && !game.clearing());
        }
        expect("G77 a restored card is back", game.cardsOut == 1 && game.restored == 1);
        game.leave();
        game = open();
        game.createGame();
        expect("G77 cards that are out are kept for the next game", game.cardsOut == 1);
        game.ready();
        game.show(Screen.CARDS);
        expect("G77 cards are only lost under Restore", !game.canLoseCards());
        game.setCardMode(Game.CardMode.RESTORE);
        to(game.startAt);
        game.cardsLost();
        expect("G77 and not during the game", game.cardsOut == 1);
        to(game.endAt);
        game.cardsLost();
        expect("G77 lost cards are off the list", game.cardsOut == 0 && said(Key.CARDS_LOST) && !game.canLoseCards());
        game.leave();
    }

    static void joiningAgain() {
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        game.setAlsoHunts(true);
        to(game.startAt);
        game.hunterHandsIn(4);
        game.show(Screen.HUNT);
        game.present(token(2));
        long end = game.endAt;
        game.leave();
        expect("G74 a leader keeps the tokens of the team and the own ones", kept() == 5);
        scan(Role.LEADER, 1, 2);
        expect("G74 and has them again as the new leader", game.received == 5 && game.kind == Kind.HUNTERS && game.toDo() == 5);
        game.leave();
        expect("G74 leaving again at once loses nothing", kept() == 5);
        scan(Role.LEADER, 1, 3);
        to(end);
        hold = true;
        game.handInReceived();
        game.hunterHandsIn(2);
        waiting.done();
        hold = false;
        expect("tokens that come in while handing in still have to go", game.received == 7 && game.toDo() == 7 && game.told);
        game.handInReceived();
        game.hunterHandsIn(1);
        expect("and so do those that come in afterwards", game.toDo() == 8);
        game.leave();

        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTERS);
        game.chooseKind(Kind.HUNTED);  // so there is something to tell
        hold = true;
        game.tellMaster();
        to(game.endAt + 3_600_000);
        expect("a phone doesn't leave during an exchange", game.busy && game.role == Role.LEADER);
        waiting.done();
        hold = false;
        game.leave();
        join(Role.LEADER, 1);
        game.joinAs(Kind.HUNTERS);
        to(game.endAt + 3_600_000);
        expect("a leader without tokens stays until that is handed in too", game.role == Role.LEADER);
        game.handInReceived();
        to(game.endAt + 3_602_000);
        expect("and then it leaves", game.role == Role.NONE);

        join(Role.RECEIVER, 2);
        game.leave();
        scan(Role.RECEIVER, 2, 1);
        to(game.startAt);
        game.present(token(2));
        expect("a receiver who joined again still has to hand in", game.toDo() == 1 && !game.handedInAll);
        to(game.endAt);
        game.handInReceived();
        game.leave();
        game = open();
        scan(Role.RECEIVER, 2, 1);
        expect("and not twice", game.received == 1 && game.handedInAll);

        hunter();
        scan(Role.RECEIVER, 1, 1);
        expect("G74 another role in the same game loses nothing", !game.losesTokens());
        game.answer(true);
        game.present(token(1));
        game.leave();
        game = open();
        expect("G74 both can be handed in again", game.toHandInAgain().size() == 2 && kept() == 4);
        scan(Role.HUNTER, 1, 1);
        expect("G74 and the first role gets its tokens back", game.held == 1 && game.handedIn == 2);
        String mine = code;
        code = "elsewhere";
        scan(Role.HUNTER, 1, 1);
        expect("G71 another game does", game.losesTokens());
        code = mine;

        game.leave();
        join(Role.LEADER, 2);
        game.joinAs(Kind.HUNTED);
        game.limit = 10;
        to(game.startAt);
        game.start();
        game.show(Screen.HAND_OUT);
        game.present(empty(2));
        game.leave();
        scan(Role.LEADER, 2, 1);
        expect("the same leader goes on counting", game.handedOut == 1 && game.limit == 10 && game.handingOut());
        scan(Role.LEADER, 2, 2);
        game.joinAs(Kind.HUNTED);
        expect("a new leader has the full limit", game.handedOut == 0 && game.limit == 10);
        scan(Role.LEADER, 2, 1);
        expect("an older code is no reason to stop", said(Key.CODE_USED) && !game.replaced && game.leader == 2);
        refuse = true;
        game.told = false;
        game.tellMaster();
        refuse = false;
        Card card = empty(2);
        game.present(card);
        expect("G47 a replaced leader loads no cards", tabs(Screen.TEAM, Screen.CHECK) && card.written == 0 && !game.handingOut());
        game.scanned(new Ports.Code(CodeState.OK, Role.LEADER, 2, "https://example.org/new", code, 3));
        game.joinAs(Kind.HUNTED);
        expect("G64 a new code brings its own address", game.gameLink().equals("https://example.org/new"));
        game.leave();
    }

    /** The Game Master leads a team too. */
    static void ownTeam() {
        game.createGame();
        game.setTeamCount(3);
        game.ready();
        game.lead(1);
        game.chooseKind(Kind.HUNTERS);
        to(game.startAt);
        game.hunterHandsIn(7);
        game.replaceLeader(1);
        expect("the Game Master's team keeps its tokens without its leader", game.teams[1].tokens == 7 && !game.leading);
        game.lead(2);
        game.chooseKind(Kind.HUNTERS);
        expect("and they don't count for the next team", game.received == 0);
        game.replaceLeader(2);
        game.lead(1);
        expect("nor are they lost after leading it again", game.teams[1].tokens == 7 && game.teams[1].kind == Kind.HUNTERS);
        game.chooseKind(Kind.HUNTERS);
        game.hunterHandsIn(2);
        to(game.endAt);
        expect("G75 the own team is handed in, not closed", !game.canClose(1));
        game.handInReceived();
        expect("everything counts once", game.teams[1].tokens == 9 && game.teams[1].handedIn());
        game.hunterHandsIn(3);
        game = open();
        expect("what comes in later opens the team again", !game.teams[1].handedIn() && game.toDo() == 5);
        game.handInReceived();
        expect("and counts once too", game.teams[1].tokens == 12 && game.teams[1].handedIn() && game.teams[1].phones == 1);

        game.teamJoins(3);
        game.setMasterReceiving(true);
        game.teamHandsIn(3, Kind.HUNTERS, 4, 1, 1);
        game.teamTells(3, Kind.HUNTED);
        expect("tokens show the kind of a team, whatever its leader told", game.teams[3].kind == Kind.HUNTERS);
        game.replaceLeader(3);
        expect("a team that had handed in is open again with a new leader, and keeps its tokens", !game.teams[3].handedIn()
                && game.teams[3].tokens == 4 && !game.complete());
        game.teamTells(3, Kind.HUNTED);
        game.leave();
        game.createGame();
        game.ready();
        game.teamJoins(3);
        expect("no closing before the end", !game.canClose(3));
        game.leave();
        game.cardsOut = 0;
        game.createGame();
        game.show(Screen.CARDS);
        game.setCardMode(Game.CardMode.RESTORE);
        game.present(empty(1));
        expect("never fewer than no cards out", game.cardsOut == 0);
        game.leave();
    }

    /** What the previous version of the app really saved. */
    static void oldSave() {
        String teams = "0,true,true,HUNTERS,5 1,true,false,HUNTED,0 2,false,false,UNDECIDED,0 3,false,false,UNDECIDED,0"
                + " 4,false,false,UNDECIDED,0 5,false,false,UNDECIDED,0 6,false,false,UNDECIDED,0 - -";
        String rest = " 0 false false false true false true true 2 0 0 false ";
        saved = "MASTER 0 UNDECIDED " + (now - 10) + " " + (now - 5) + " 0 0 0 0 0 0" + rest + teams;
        game = open();
        expect("a game of the previous version: teams that handed in", game.role == Role.MASTER && game.teams[1].handedIn()
                && game.teams[1].tokens == 5 && !game.teams[2].handedIn() && game.teams[2].joined);
        saved = "HUNTER 1 HUNTERS " + (now - 10) + " " + (now + 3_600_000) + " 0 1 2 0 0 0" + rest + teams;
        game = open();
        scan(Role.HUNTER, 1, 2);
        expect("a hunter of the previous version keeps the tokens with a new leader", game.held == 3 && said(Key.NEW_LEADER));
        game.leave();
    }
}
