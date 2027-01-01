package nl.pe1mew.ctfgui.sim;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import nl.pe1mew.ctfgui.MainActivity;
import nl.pe1mew.ctfgui.engine.Game;
import nl.pe1mew.ctfgui.engine.Game.Kind;
import nl.pe1mew.ctfgui.engine.Game.Role;
import nl.pe1mew.ctfgui.engine.Ports;
import nl.pe1mew.ctfgui.engine.Ports.CodeState;
import nl.pe1mew.ctfgui.engine.Ports.Outcome;
import nl.pe1mew.ctfgui.engine.Ports.What;

/** Not part of the design: here you pretend that something happens outside the app. Always looks the same: dashed. */
public final class SimulatePanel {
    private static final String[] TEAMS = {"", "Red", "Blue", "Green", "Orange", "Yellow", "Purple", "Pink"};
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static int cardTeam = 2;

    private final MainActivity activity;
    private final Game game;
    private final World world;
    private final LinearLayout content;

    private SimulatePanel(MainActivity activity, Game game, World world) {
        this.activity = activity;
        this.game = game;
        this.world = world;
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackground(shape(activity, 14));
        int space = dp(activity, 14);
        content.setPadding(space, space, space, space);
        fill();
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable shape(Context context, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.parseColor("#202A30"));
        shape.setCornerRadius(dp(context, radius));
        shape.setStroke(dp(context, 1.5f), Color.parseColor("#80CBC4"), dp(context, 6), dp(context, 4));
        return shape;
    }

    /** The button that opens this panel. It can be dragged out of the way. */
    public static View button(MainActivity activity, Game game, World world, int unused) {
        TextView button = small(activity, "SIM", () -> activity.openOverlay(new SimulatePanel(activity, game, world).content));
        button.setPadding(0, 0, 0, 0);
        button.setAlpha(0.8f);
        button.setOnTouchListener(new View.OnTouchListener() {
            private float x, y;
            private boolean moved;

            @Override
            public boolean onTouch(View view, android.view.MotionEvent event) {
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        x = event.getRawX() - view.getTranslationX();
                        y = event.getRawY() - view.getTranslationY();
                        moved = false;
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - x - view.getTranslationX(), dy = event.getRawY() - y - view.getTranslationY();
                        if (moved || Math.abs(dx) + Math.abs(dy) > dp(activity, 12)) {
                            moved = true;
                            view.setTranslationX(event.getRawX() - x);
                            view.setTranslationY(event.getRawY() - y);
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                        if (!moved) {
                            view.performClick();
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
        return button;
    }

    public static TextView small(Context context, String label, Runnable action) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextSize(14);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextColor(Color.parseColor("#B2DFDB"));
        view.setGravity(Gravity.CENTER);
        view.setBackground(shape(context, 8));
        view.setPadding(dp(context, 8), dp(context, 10), dp(context, 8), dp(context, 10));
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private static LinearLayout rows(Context context, LinearLayout to, int perRow, TextView... buttons) {
        LinearLayout row = null;
        for (int i = 0; i < buttons.length; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(context);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
                params.topMargin = dp(context, 5);
                to.addView(row, params);
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, MATCH, 1);
            params.rightMargin = dp(context, i % perRow == perRow - 1 || i == buttons.length - 1 ? 0 : 5);
            row.addView(buttons[i], params);
        }
        return to;
    }

    private void head(String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(13);
        view.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        view.setTextColor(Color.parseColor("#80CBC4"));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(activity, 12);
        content.addView(view, params);
    }

    /** Do it, and close the panel so that the result can be seen. */
    private TextView act(String label, Runnable action) {
        return small(activity, label, () -> {
            activity.closeOverlay();
            action.run();
        });
    }

    /** Change something and stay in the panel. */
    private TextView set(String label, Runnable action) {
        return small(activity, label, () -> {
            action.run();
            game.changed();
            content.removeAllViews();
            fill();
        });
    }

    private TextView card(String label, What what, Outcome outcome) {
        return act(label, () -> game.present(World.card(what, cardTeam, outcome)));
    }

    private void fill() {
        head("SIMULATE - not part of the design");
        head("HOLD A CARD AGAINST THE PHONE, OF TEAM:");
        rows(activity, content, 3, set("<", () -> cardTeam = (cardTeam + 5) % 7 + 1), small(activity, TEAMS[cardTeam], () -> { }),
                set(">", () -> cardTeam = cardTeam % 7 + 1));
        rows(activity, content, 2, card("with token", What.TOKEN, Outcome.DONE), card("empty", What.EMPTY, Outcome.DONE),
                card("moved too early", What.MOVED, Outcome.DONE), card("half taken", What.TOKEN, Outcome.HALF),
                card("false token", What.TOKEN, Outcome.INVALID), card("not a game card", What.NOT_GAME, Outcome.DONE),
                card("copied token", What.COPY, Outcome.DONE), card("of another game", What.OTHER_GAME, Outcome.DONE),
                card("used for other", What.REUSED, Outcome.DONE));

        head("OTHER PHONES");
        rows(activity, content, 2,
                set("they answer: " + world.reply.name().toLowerCase(java.util.Locale.ROOT), () ->
                        world.reply = World.Reply.values()[(world.reply.ordinal() + 1) % World.Reply.values().length]),
                act("hunter hands in 3", () -> game.hunterHandsIn(3, "1234567".replace("" + game.team, "").substring(0, 3))),
                set("game nearby: " + (game.gameNearby ? "yes" : "no"), () -> {
                    game.gameNearby = !game.gameNearby;
                    game.teamsNearby.clear();
                }),
                set("Red+Blue ready: " + (game.teamsNearby.isEmpty() ? "no" : "yes"), () -> {
                    boolean none = game.teamsNearby.isEmpty();
                    game.teamsNearby.clear();
                    if (none) {
                        game.gameNearby = true;
                        game.teamsNearby.add(1);
                        game.teamsNearby.add(2);
                    }
                }));
        if (game.role == Role.MASTER) {
            rows(activity, content, 2, act("all leaders join", () -> {
                for (int i = 1; i <= game.teamCount; i++) {
                    if (!game.teams[i].joined) {
                        game.teamJoins(i);
                    }
                }
            }), act("next leader tells kind", () -> {
                for (int i = 1; i <= game.teamCount; i++) {
                    if (untold(i)) {
                        game.teamTells(i, likely(game.teams[i], i));
                        return;
                    }
                }
            }), act("next leader changes it", () -> {
                for (int i = 1; i <= game.teamCount; i++) {
                    if (untold(i)) {
                        game.teamTells(i, likely(game.teams[i], i) == Kind.HUNTED ? Kind.HUNTERS : Kind.HUNTED);
                        return;
                    }
                }
            }), act("next team hands in", () -> handIn(2, 2)), act("one phone of 2 breaks", () -> handIn(2, 1)));
        }

        head("THIS PHONE");
        rows(activity, content, 3, set("NFC " + (game.nfc ? "on" : "off"), () -> game.nfc = !game.nfc),
                set("BT " + (game.bluetooth ? "on" : "off"), () -> game.bluetooth = !game.bluetooth),
                set("batt " + game.battery + "%", () -> game.battery = game.battery > 30 ? 15 : 80),
                set("animations " + (MainActivity.still ? "off" : "on"), () -> MainActivity.still = !MainActivity.still));

        head("TIME");
        rows(activity, content, 2, time("13 s before start", () -> game.startAt - 13_000), time("10 min before start", () -> game.startAt - 604_000),
                time("halfway", () -> (game.startAt + game.endAt) / 2),
                time("5 s before 10 min", () -> game.endAt - 605_000), time("5 s before 1 min", () -> game.endAt - 65_000),
                time("5 s before the end", () -> game.endAt - 5000), act("a day after the end", () -> {
                    long end = game.role == Role.NONE && game.last() != null ? game.last().end : game.endAt;
                    world.setTime(Math.max(end, world.now()) + 24 * 3_600_000L);
                    game.tick();
                    game.changed();
                }), act("real time", () -> world.setTime(0)));

        head("BE SOMEONE ELSE, HALFWAY THROUGH A GAME");
        rows(activity, content, 2, be("hunter, Red", Role.HUNTER, 1, Kind.HUNTERS), be("receiver, Blue", Role.RECEIVER, 2, Kind.HUNTED),
                be("leader hunters, Red", Role.LEADER, 1, Kind.HUNTERS), be("leader hunted, Blue", Role.LEADER, 2, Kind.HUNTED),
                be("Game Master", Role.MASTER, 0, Kind.UNDECIDED), be("master + leader Green", Role.MASTER, 3, Kind.HUNTERS),
                act("hunter, Yellow", () -> become(Role.HUNTER, 5, Kind.HUNTERS)), act("nobody", game::leave));
        rows(activity, content, 1, small(activity, "last score sent: " + world.lastScore, () -> { }), act("close", () -> { }));
    }

    private static Kind usual(int team) {
        return team % 2 == 1 ? Kind.HUNTERS : Kind.HUNTED;
    }

    /** What the Game Master chose, or a guess. */
    private static Kind likely(Game.Team team, int number) {
        return team.kind == Kind.UNDECIDED ? usual(number) : team.kind;
    }

    private boolean untold(int team) {
        return game.teams[team].joined && !game.teams[team].told && !(game.leading && game.team == team);
    }

    /** A leader who agrees with the Game Master. */
    public static void leaderJoins(Game game, int team) {
        game.teamJoins(team);
        game.teamTells(team, likely(game.teams[team], team));
    }

    private void handIn(int phones, int finished) {
        for (int i = 1; i <= game.teamCount; i++) {
            Game.Team team = game.teams[i];
            if (team.plays() && !team.handedIn() && !(game.leading && game.team == i && game.kind != Kind.HUNTED) && (finished == phones || !team.halfway())) {
                game.teamHandsIn(i, likely(team, i), 6 + (i * 7) % 13, phones, finished);
                return;
            }
        }
    }

    private TextView time(String label, java.util.function.LongSupplier when) {
        return act(label, () -> {
            if (game.role != Role.NONE && game.endAt > 0) {
                world.setTime(when.getAsLong());
                game.tick();
                game.changed();
            }
        });
    }

    private TextView be(String label, Role role, int team, Kind kind) {
        return act(label, () -> become(role, team, kind));
    }

    /** Puts the app in a likely state, so that a screen can be judged right away. */
    private void become(Role role, int team, Kind kind) {
        game.leave();
        world.setTime(0);
        if (role == Role.MASTER) {
            game.createGame();
            game.ready();
            for (int i = 1; i <= game.teamCount; i++) {
                if (i != team) {
                    game.teamJoins(i);
                    if (i < game.teamCount) {  // the last one hasn't told yet
                        game.teamTells(i, usual(i));
                    }
                }
            }
            if (team > 0) {
                game.lead(team);
                game.chooseKind(kind);
            }
        } else {
            // Join as with a code, so that everything that comes with it is there too.
            game.scanned(new Ports.Code(CodeState.OK, role == Role.LEADER ? Role.HUNTER : role, team, "https://example.org/ctf",
                    newGame(), 1));
            game.role = role;
            game.team = team;
            game.animal = team - 1;
            game.kind = kind;
            game.told = role == Role.LEADER;
            game.startAt = world.now() - 30 * 60_000;
            game.endAt = world.now() + 42 * 60_000;
        }
        if (role == Role.MASTER) {
            long length = game.endAt - game.startAt;
            game.startAt = world.now() - 30 * 60_000;
            game.endAt = game.startAt + length;
        }
        game.started = kind == Kind.HUNTED && role != Role.RECEIVER;  // only a leader presses Start
        game.held = role == Role.HUNTER ? 3 : 0;
        game.received = role == Role.RECEIVER || kind == Kind.HUNTERS && role != Role.HUNTER ? 11 : 0;
        game.handedOut = kind == Kind.HUNTED && role == Role.LEADER ? 17 : 0;
        game.myCards = role == Role.LEADER && kind == Kind.HUNTED ? 6 : 0;
        game.message = null;
        game.show(game.tabs().get(0));
        game.changed();
    }

    /** What the pretended camera can see. */
    public static View codes(MainActivity activity, Game game, Runnable close) {
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        Role role = game.role != Role.NONE ? game.role : game.last() != null ? game.last().role : Role.NONE;
        if (role != Role.NONE) {  // this team, in the game that this phone is in, or was in last
            int team = game.role != Role.NONE ? game.team : game.last().team, leader = game.role != Role.NONE ? game.leader : game.last().leader;
            rows(activity, list, 2, code(activity, close, game, "my team: new leader", role, team, leader + 1),
                    code(activity, close, game, "my team: same leader", role, team, leader),
                    code(activity, close, game, "my team: old leader", role, team, leader - 1));
        }
        return rows(activity, list, 2, code(activity, game, close, "hunter, Red", CodeState.OK, Role.HUNTER, 1),
                code(activity, game, close, "hunter, Green", CodeState.OK, Role.HUNTER, 3),
                code(activity, game, close, "receiver, Blue", CodeState.OK, Role.RECEIVER, 2),
                code(activity, game, close, "leader, Orange", CodeState.OK, Role.LEADER, 4),
                setCode(activity, game, close, "leader, Blue: set to hunted", 2, Kind.HUNTED),
                setCode(activity, game, close, "leader, Red: set to hunters", 1, Kind.HUNTERS),
                code(activity, game, close, "code too old", CodeState.OLD, Role.HUNTER, 1),
                code(activity, game, close, "another code", CodeState.WRONG, Role.HUNTER, 1));
    }

    private static TextView code(MainActivity activity, Game game, Runnable close, String label, CodeState state, Role role, int team) {
        return small(activity, label, () -> {
            close.run();
            game.scanned(new Ports.Code(state, role, team, "https://example.org/ctf", newGame(), 1));
        });
    }

    private static TextView code(MainActivity activity, Runnable close, Game game, String label, Role role, int team, int leader) {
        return small(activity, label, () -> {
            close.run();
            game.scanned(new Ports.Code(CodeState.OK, role, team, "https://example.org/ctf", game.lastGame(), leader,
                    role == Role.LEADER ? game.kind : Kind.UNDECIDED));
        });
    }

    /** For a leader, with a choice of the Game Master in it (G81). */
    private static TextView setCode(MainActivity activity, Game game, Runnable close, String label, int team, Kind kind) {
        return small(activity, label, () -> {
            close.run();
            game.scanned(new Ports.Code(CodeState.OK, Role.LEADER, team, "https://example.org/ctf", newGame(), 1, kind));
        });
    }

    private static String newGame() {
        return "game" + System.currentTimeMillis();
    }
}
