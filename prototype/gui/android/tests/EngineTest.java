import java.util.Arrays;

import nl.pe1mew.ctfgui.engine.Game;
import nl.pe1mew.ctfgui.engine.Game.Kind;
import nl.pe1mew.ctfgui.engine.Game.Role;
import nl.pe1mew.ctfgui.engine.Game.Screen;
import nl.pe1mew.ctfgui.engine.Link;
import nl.pe1mew.ctfgui.engine.Message.Key;
import nl.pe1mew.ctfgui.engine.Ports;
import nl.pe1mew.ctfgui.engine.Ports.CodeState;
import nl.pe1mew.ctfgui.engine.Ports.Outcome;
import nl.pe1mew.ctfgui.engine.Ports.What;

/** Checks the behaviour against the rules in GUI-DESIGN.md, without a phone. */
public class EngineTest {
    static final String HELP = "https://example.org/help";
    static long now = 1_800_000_000_000L;
    static String saved;
    static boolean answers = true, hold;
    static int score = -1, changes;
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
            public void handIn(int tokens, Ports.Answer a) { answer(a); }
            public void joinAsLeader(Ports.Answer a) { answer(a); }
            public void stop() { }
            public void sendScore(int team, int tokens) { score = tokens; }
            void answer(Ports.Answer a) { if (hold) waiting = a; else if (answers) a.done(); else a.none(); }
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
    static void join(Role role, int team) { game.scanned(new Ports.Code(CodeState.OK, role, team, HELP)); }
    static void to(long time) { now = time; game.tick(); }

    public static void main(String[] args) {
        game = open();
        expect("start: Join and Check", tabs(Screen.JOIN, Screen.CHECK) && game.screen() == Screen.JOIN);
        Card card = token(2);
        game.present(card);
        expect("G33 a card is only checked, and the app jumps to Check", game.screen() == Screen.CHECK
                && game.checked == What.TOKEN && card.written == 0 && game.takeChecked() == null);
        game.scanned(new Ports.Code(CodeState.OLD, Role.HUNTER, 1, HELP));
        expect("G43 an old code is refused", said(Key.CODE_OLD) && game.role == Role.NONE);
        game.scanned(new Ports.Code(CodeState.WRONG, Role.HUNTER, 1, HELP));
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
        join(Role.HUNTER, 1);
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
        expect("a leader chooses a kind first", tabs(Screen.TEAM, Screen.CHECK) && game.kind == Kind.UNDECIDED);
        game.chooseKind(Kind.HUNTED);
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
        game.chooseKind(Kind.HUNTERS);
        expect("hunters, before the start", tabs(Screen.TEAM, Screen.CHECK));
        game.setAlsoHunts(true);
        to(game.startAt);
        expect("G39 a leader who also hunts", tabs(Screen.RECEIVE, Screen.HUNT, Screen.TEAM, Screen.CHECK));
        game.show(Screen.RECEIVE);
        game.hunterHandsIn(2);
        expect("nothing comes in when not receiving", game.received == 0);
        game.setReceiving(true);
        game.hunterHandsIn(2);
        expect("G53 tokens come in, and the score is sent", game.received == 2 && score == 2);
        card = token(2);
        game.present(card);
        expect("a card on the leader's Receive is only checked", card.written == 0 && game.screen() == Screen.CHECK);
        game.show(Screen.HUNT);
        game.present(token(2));
        game.handInHeld();
        expect("the leader's own tokens count too", game.received == 3 && score == 3 && game.held == 0);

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
        expect("all joined, both kinds", game.countJoined() == 4 && !game.oneKind());
        to(game.startAt);
        game.setReceiving(true);
        game.hunterHandsIn(14);
        expect("hunters hand in to the Game Master as their leader", game.received == 14 && !game.teams[1].handedIn);
        to(game.endAt);
        expect("Result only after the end", tabs(Screen.GAME, Screen.CARDS, Screen.TEAMS, Screen.RESULT, Screen.RECEIVE,
                Screen.TEAM, Screen.CHECK));
        game.handInReceived();
        expect("the own team counts without sending anything", game.teams[1].handedIn && game.teams[1].tokens == 14);
        game.setMasterReceiving(true);
        int[] tokens = {0, 14, 9, 14, 20};
        for (int i = 2; i <= 4; i++) {
            game.teamHandsIn(i, tokens[i]);
        }
        expect("G48 two rankings and totals", game.complete() && game.total(Kind.HUNTERS) == 28
                && game.total(Kind.HUNTED) == 29 && game.ranking(Kind.HUNTED).get(0).team == 4);
        expect("equal teams share a place", game.ranking(Kind.HUNTERS).get(1).place == 1);
        huntingMode();
        copies();
        lostAndFound();
        onlineHelp();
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
        game.chooseKind(Kind.HUNTED);
        game.show(Screen.HAND_OUT);
        game.setDimmed(true);
        expect("G55 not before handing out has started", !game.dimmed());
        game.start();
        game.setDimmed(true);
        game.present(empty(2));
        expect("G55 a leader who hands out too, also after an early start", game.dimmed() && game.handedOut == 1);
        game.leave();
        join(Role.LEADER, 1);
        game.chooseKind(Kind.HUNTERS);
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
        game.chooseKind(Kind.HUNTED);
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
        saved = saved.substring(0, saved.lastIndexOf(' '));
        saved = saved.substring(0, saved.lastIndexOf(' '));  // that one had no addresses at the end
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
            join(role, 1);
            expect("G64 the address comes with the code: " + role, game.gameLink().equals(HELP));
        }
        game = open();
        expect("G64 also after opening the app again", game.gameLink().equals(HELP));
        expect("G64 and a player's phone keeps its own address apart", game.link.equals("https://example.org/mine"));
        for (String bad : new String[]{"http://example.org", "tel:123", "javascript:alert(1)", "intent://x.y#Intent;end", ""}) {
            game.scanned(new Ports.Code(CodeState.OK, Role.HUNTER, 1, bad));
            if (!game.gameLink().isEmpty()) {
                expect("G64 refused in a code: " + bad, false);
            }
        }
        expect("G64 a code can't lead to anything but an https page", game.role == Role.HUNTER);
        join(Role.HUNTER, 1);
        game.leave();
        expect("G64 forgotten after the game", game.gameLink().isEmpty());
        game.createGame();
        expect("G64 the Game Master uses the own address", game.gameLink().equals("https://example.org/mine"));
    }
}
