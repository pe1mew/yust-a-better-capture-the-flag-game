package nl.pe1mew.ctfgui;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.app.Activity;
import android.app.UiModeManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import nl.pe1mew.ctfgui.engine.Game;
import nl.pe1mew.ctfgui.engine.Game.Kind;
import nl.pe1mew.ctfgui.engine.Game.Phase;
import nl.pe1mew.ctfgui.engine.Game.Role;
import nl.pe1mew.ctfgui.engine.Game.Screen;
import nl.pe1mew.ctfgui.engine.Link;
import nl.pe1mew.ctfgui.engine.Message;
import nl.pe1mew.ctfgui.engine.Ports;
import nl.pe1mew.ctfgui.sim.SimulatePanel;
import nl.pe1mew.ctfgui.sim.World;

/** Draws the state of the engine. All behaviour is in {@link Game}; numbers such as G26 refer to GUI-DESIGN.md. */
public class MainActivity extends Activity implements Game.Listener, Pager.Host {
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT, WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final long CODE_MS = 30_000, HOLD_MS = 1000, HINT_MS = 5000, HALF_AGAIN_MS = 5000;
    private static final int HALF_TIMES = 6;

    /** Pretends that the phone is set to remove animations (G90). */
    public static boolean still;

    private SharedPreferences settings;
    private World world;
    private Game game;
    private Look look;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Runnable> everySecond = new ArrayList<>();
    private FrameLayout root, overlay, messages, night;
    private SettingsScreen settingsScreen;  // only while it is open
    private AlertDialog dialog;
    private LinearLayout top, sheet;
    private static final int MENU = 58;
    private HorizontalScrollView tabRow;
    private Pager pager;
    private TextView time;
    private View strip, simulate;
    private boolean sheetOpen;
    private int tabScroll;

    // --- start ---

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("settings", MODE_PRIVATE);
    }

    @Override
    protected void attachBaseContext(Context base) {
        String language = settings(base).getString("language", "");
        if (!language.isEmpty()) {
            Configuration configuration = new Configuration();
            configuration.setLocale(new Locale(language));
            base = base.createConfigurationContext(configuration);
        }
        super.attachBaseContext(base);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        settings = settings(this);
        look = new Look(this, dark(getApplicationContext().getResources().getConfiguration()));
        world = new World(getSharedPreferences("game", MODE_PRIVATE), this);
        game = new Game(world, world, world);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        root.setBackgroundColor(barColor());
        LinearLayout column = column();
        top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(barColor());
        column.addView(top, new LinearLayout.LayoutParams(MATCH, look.dp(60)));
        pager = new Pager(this, this, getResources().getDisplayMetrics().density);
        column.addView(pager, new LinearLayout.LayoutParams(MATCH, 0, 1));
        column.addView(new View(this), new LinearLayout.LayoutParams(MATCH, look.dp(56)));  // room for the strip
        root.addView(column);
        messages = new FrameLayout(this);
        root.addView(messages);
        sheet = column();
        root.addView(sheet, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM));
        night = new FrameLayout(this);
        root.addView(night);
        overlay = new FrameLayout(this);
        root.addView(overlay);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);  // or it is a white bar in the dark theme
        }
        lightBars();
        simulate = SimulatePanel.button(this, game, world, look.dp(1));
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(look.dp(52), look.dp(34), Gravity.TOP | Gravity.END);
        place.topMargin = look.dp(68);
        place.rightMargin = look.dp(40);
        root.addView(simulate, place);
        if (Build.VERSION.SDK_INT >= 34) {
            BackSwipe.install(this, pager, this::closeSomething);
        }
        game.listen(this);
        if (getLastNonConfigurationInstance() instanceof Object[]) {  // after recreate()
            Object[] before = (Object[]) getLastNonConfigurationInstance();
            game.goOnFrom((Game) before[0]);
            messageLeft = (Long) before[1];
        }
        if (state != null) {  // for example when the phone switches to its dark theme in the evening
            game.show(Screen.valueOf(state.getString("screen", game.screen().name())));
            game.setDimmed(state.getBoolean("dimmed"));
        }
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        changed();
        if (state != null && state.getBoolean("settings")) {  // after choosing another language or theme
            showSettings();
        } else if (game.question != Game.Question.NONE) {
            ask(game.question);
        }
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return new Object[]{game, messageLeft};
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("screen", game.screen().name());
        state.putBoolean("dimmed", game.dimmed());
        state.putBoolean("settings", settingsScreen != null);
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) {
            dialog.dismiss();
        }
        world.stop();
        super.onDestroy();
        unregisterReceiver(screenOff);
        handler.removeCallbacksAndMessages(null);
    }

    /** The power button was pressed: nothing is captured then (G59). */
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (game.dimmed()) {
                signal(VibrationEffect.createWaveform(new long[]{0, 80, 80, 80, 80, 80, 80, 80, 80, 80}, -1));
            }
        }
    };

    private boolean dark(Configuration phone) {
        int theme = settings.getInt("theme", 0);
        return theme == 2 || (theme == 0 && (phone.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
    }

    private boolean otherTheme;

    /** The phone went dark or light. In hunting mode that waits: a new window would light up for a moment. */
    @Override
    public void onConfigurationChanged(Configuration phone) {
        super.onConfigurationChanged(phone);
        otherTheme = dark(phone) != look.dark;
        if (otherTheme && !game.dimmed()) {
            recreate();
        }
    }

    private void lightBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            int both = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            root.post(() -> {
                if (root.getWindowInsetsController() != null) {
                    root.getWindowInsetsController().setSystemBarsAppearance(look.dark ? 0 : both, both);
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(clock);
        visible = true;
        countMessage();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(clock);
        visible = false;
        countMessage();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!closeSomething()) {
            super.onBackPressed();
        }
    }

    /** What a real back button does. */
    private boolean closeSomething() {
        if (game.dimmed() && overlay.getChildCount() == 0) {
            return true;  // touching does nothing (G56)
        }
        if (overlay.getChildCount() > 0) {
            closeOverlay();
            game.answer(false);  // if it was a question
        } else if (sheetOpen) {
            openSheet(false);
        } else {
            moveTaskToBack(true);
        }
        return true;
    }

    /** What moves can be seen, so it has to go on. */
    private boolean seen() {
        return visible && !game.dimmed() && overlay.getChildCount() == 0;
    }

    /** The same for a message: the settings leave it on top. */
    private boolean messageSeen() {
        return visible && !game.dimmed() && (overlay.getChildCount() == 0 || settingsScreen != null);
    }

    private static double since(long moment) {
        return (SystemClock.uptimeMillis() - moment) / 1000.0;
    }

    private Motion.Pieces pieces(int line, int team) {
        return new Motion.Pieces(look, line, team, this::animalOf);
    }

    private final Runnable clock = new Runnable() {
        @Override
        public void run() {
            game.tick();
            for (Runnable update : new ArrayList<>(everySecond)) {
                update.run();
            }
            // While counting down exactly when a second has passed, for the number and the vibration
            handler.postDelayed(this, game.countsDown() ? Math.min(500, game.timeLeft() % 1000 + 1) : 500);
        }
    };

    // --- the engine tells us something ---

    private boolean waitingToDraw;
    /** When something began, in the time of SystemClock.uptimeMillis, or 0. */
    private long busySince, linkedSince, messageSince, swellSince, startedSince, shownSince;
    /** The message that is on the screen. */
    private Message shown;
    /** "Start!" is on the screen. */
    private boolean startShown;

    @Override
    public void changed() {
        if (pager.sliding()) {
            waitingToDraw = true;  // not while a screen is sliding along with the finger
            return;
        }
        waitingToDraw = false;
        long now = SystemClock.uptimeMillis();
        busySince = game.busy ? busySince == 0 ? now : busySince : 0;
        linkedSince = game.linked ? linkedSince == 0 ? now : linkedSince : 0;
        if (game.message == null && shown != null && !game.dimmed() && shown.number(game)) {
            swellSince = now;  // the message is gone: now the number can be seen (G86)
        }
        if (shown != game.message) {
            shownSince = now;
        }
        shown = game.message;
        startShown = false;
        everySecond.clear();
        drawTop();
        pager.show(build(game.screen()));
        drawSheet();
        drawMessage();
        drawNight();
        handler.post(() -> {
            for (Runnable update : new ArrayList<>(everySecond)) {
                update.run();
            }
        });
    }

    @Override
    public void message(Message message) {
        handler.removeCallbacks(halfAgain);
        if (message.key == Message.Key.HALF) {
            halfTimes = 0;
            halfAgain.run();
        } else {
            signal(message.kind == Message.Kind.SUCCESS ? VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE)
                : VibrationEffect.createWaveform(new long[]{0, 80, 100, 80}, -1));
            handler.postDelayed(halfAgain, HALF_AGAIN_MS);  // if a card is still only half taken
        }
        sound(message.kind == Message.Kind.SUCCESS);
        handler.removeCallbacks(fade);
        counting = false;
        messageSince = SystemClock.uptimeMillis();
        startedSince = 0;  // a message ends "Start!" (G88)
        messageLeft = message.seconds() * 1000L + (fills(message) ? (long) (Motion.JOINED * 1000) : 0);
        countMessage();
    }

    private void sound(boolean success) {
        if (!game.dimmed() && settings.getBoolean("sound", false)) {
            try {
                new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80).startTone(success ? ToneGenerator.TONE_PROP_ACK
                        : ToneGenerator.TONE_PROP_NACK, 200);
            } catch (RuntimeException e) {
                // No sound available; the vibration is enough.
            }
        }
    }

    /** First the colour of the team fills the screen, and then the message is there. */
    private static boolean fills(Message message) {
        return message.move == Message.Move.JOIN && Motion.allowed();
    }

    /** One short, at 3, 2 and 1 (G92). */
    @Override
    public void second(int left) {
        signal(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private static final long START_MS = 2000, SWELL_MS = 300;

    @Override
    public boolean started() {
        boolean button = game.leads() && game.kind == Kind.HUNTED;  // that leader has to press Start
        if (!seen() && !button) {
            return false;
        }
        signal(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE));
        sound(true);
        startedSince = SystemClock.uptimeMillis();
        handler.postDelayed(() -> {
            if (startShown) {  // and otherwise not: a finger can be on the button Start
                changed();
            }
        }, START_MS);
        return true;
    }

    private boolean starting() {
        return startedSince != 0 && SystemClock.uptimeMillis() - startedSince < START_MS && game.phase() == Phase.RUNNING;
    }

    /** About a code that was scanned during a game (G71), or to join as a leader (G82). */
    @Override
    public void ask(Game.Question question) {
        if (question == Game.Question.KIND) {
            askKind();
            return;
        }
        String text = question == Game.Question.OLD_LEADER ? getString(R.string.ask_old_leader)
                : getString(R.string.ask_other_game) + leaveWarning(!game.losesTokens());
        LinearLayout panel = panel();
        panel.addView(look.text(text, 20, look.panelText()));
        panel.addView(button(getString(question == Game.Question.OLD_LEADER ? R.string.use_code : R.string.leave), () -> {
            closeOverlay();
            game.answer(true);
        }), gap(MATCH, WRAP, 16));
        panel.addView(button(getString(R.string.no), () -> {
            closeOverlay();
            game.answer(false);
        }), gap(MATCH, WRAP, 8));
        openOverlay(panel);
    }

    /** Only after the answer the phones connect. */
    private void askKind() {
        Kind set = game.askedKind();
        int team = game.askedTeam();
        LinearLayout panel = panel();
        panel.addView(look.bold(TextUtils.concat(animal(team), "  ", teamName(team)), 22, look.panelText()));
        panel.addView(look.text(getString(set == Kind.UNDECIDED ? R.string.choose_kind : set == Kind.HUNTED ? R.string.set_hunted
                : R.string.set_hunters), 20, look.panelText()), gap(MATCH, WRAP, 8));
        Kind first = set == Kind.UNDECIDED ? Kind.HUNTED : set;
        panel.addView(button(getString(set == Kind.UNDECIDED ? R.string.we_hunted : R.string.yes), () -> joinAs(first)), gap(MATCH, WRAP, 16));
        panel.addView(button(getString(set == Kind.UNDECIDED ? R.string.we_hunters : set == Kind.HUNTED ? R.string.no_hunters : R.string.no_hunted),
                () -> joinAs(first == Kind.HUNTED ? Kind.HUNTERS : Kind.HUNTED)), gap(MATCH, WRAP, 8));
        panel.addView(button(getString(R.string.cancel), () -> {
            closeOverlay();
            game.answer(false);
        }), gap(MATCH, WRAP, 8));
        openOverlay(panel);
    }

    private void joinAs(Kind kind) {
        closeOverlay();
        game.joinAs(kind);
    }

    /** What is left to do before leaving. Tokens stay on the phone, but not when it joins another game (G74). */
    private String leaveWarning(boolean kept) {
        StringBuilder text = new StringBuilder();
        if (game.toDo() > 0) {
            text.append("\n\n").append(getString(kept ? R.string.leave_tokens : R.string.leave_tokens_lost, game.toDo()));
        }
        if (game.cardsToTapAgain() > 0) {
            text.append("\n\n").append(getString(R.string.leave_cards, game.cardsToTapAgain()));
        }
        return text.toString();
    }

    private int halfTimes;

    /** Three long: the same card must come back (G58). In hunting mode there is nothing to read, so it is repeated. */
    private final Runnable halfAgain = new Runnable() {
        @Override
        public void run() {
            if (!game.askHalf() || halfTimes >= HALF_TIMES || (halfTimes > 0 && !game.dimmed())) {
                return;
            }
            halfTimes++;
            signal(VibrationEffect.createWaveform(new long[]{0, 400, 200, 400, 200, 400}, -1));
            handler.postDelayed(this, HALF_AGAIN_MS);
        }
    };

    private final Runnable fade = () -> game.dismiss();
    /** The app is on the screen. */
    private boolean visible;
    /** The time of a message only runs while it can be seen (G18): until messageEnds, or what was left when it stopped. */
    private boolean counting;
    private long messageLeft, messageEnds;
    private View messageBar;

    private void countMessage() {
        boolean run = messageSeen() && game.message != null && game.message.seconds() > 0;
        if (run == counting) {
            return;
        }
        if (run) {
            messageEnds = SystemClock.uptimeMillis() + messageLeft;
            handler.postDelayed(fade, messageLeft);
            if (messageBar != null) {
                messageBar.invalidate();
            }
        } else {
            messageLeft = Math.max(0, messageEnds - SystemClock.uptimeMillis());
            handler.removeCallbacks(fade);
        }
        counting = run;
    }

    /** How much of its time a message has left, from 1 to 0. */
    private double messagePart(Message message) {
        return (counting ? messageEnds - SystemClock.uptimeMillis() : messageLeft) / (message.seconds() * 1000.0);
    }

    /**
     * A vibration that says something. Marked as an alarm: Android takes other ones for touch feedback, which people switch
     * off, and ignores them when the screen is off.
     */
    private void signal(VibrationEffect effect) {
        Vibrator vibrator = getSystemService(Vibrator.class);
        if (vibrator != null && Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM));
        } else {
            buzz(effect);
        }
    }

    private void buzz(VibrationEffect effect) {
        Vibrator vibrator = getSystemService(Vibrator.class);
        if (vibrator != null) {
            vibrator.vibrate(effect);
        }
    }

    @Override
    public View neighbour(int offset) {
        Screen screen = game.busy || game.dimmed() || overlay.getChildCount() > 0 ? null : game.neighbour(offset);
        return screen == null ? null : build(screen);
    }

    @Override
    public void changed(int offset) {
        if (offset != 0) {
            buzz(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE));
            game.show(game.neighbour(offset));
        } else if (waitingToDraw) {
            changed();
        }
    }

    // --- small helpers ---

    private int barColor() {
        return Color.parseColor(look.dark ? "#0C0C0C" : "#CFD8DC");
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout.LayoutParams gap(int width, int height, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = look.dp(top);
        return params;
    }

    private String teamColor(int team) {
        return getString(getResources().getIdentifier("team_" + team, "string", getPackageName()));
    }

    private int animalOf(int team) {
        return game.role == Role.MASTER ? game.teams[team].animal : team == game.team ? game.animal : team - 1;
    }

    private String teamName(int team) {
        return teamColor(team) + " – " + getResources().getStringArray(R.array.animals)[animalOf(team)];
    }

    private CharSequence animal(int team) {
        return look.animal(animalOf(team));
    }

    private String clockTime(long at) {
        return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(at));
    }

    private static String duration(long ms) {
        long s = (ms + 999) / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private TextView button(CharSequence label, Runnable action) {
        TextView button = look.bold(label, 19, look.panelText());
        look.button(button);
        button.setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    /** Screens of the Game Master are striped, the rest of a team has the colour of the team (section 2). */
    private static boolean striped(Screen screen) {
        return screen == Screen.GAME || screen == Screen.CARDS || screen == Screen.TEAMS || screen == Screen.RESULT;
    }

    private int teamOf(Screen screen) {
        if (screen == Screen.CHECK) {
            return game.checked == Ports.What.TOKEN || game.checked == Ports.What.EMPTY ? game.checkedTeam
                    : game.checked != null ? 0
                    : game.role == Role.MASTER ? 0 : game.team;
        }
        return striped(screen) ? 0 : game.team;
    }

    // --- tabs and menu ---

    private int icon(Screen screen) {
        return getResources().getIdentifier("ic_" + screen.name().toLowerCase(Locale.ROOT), "drawable", getPackageName());
    }

    private String title(Screen screen) {
        return getString(getResources().getIdentifier("tab_" + screen.name().toLowerCase(Locale.ROOT), "string",
                getPackageName()));
    }

    /** All equally wide. Up to five fit; more than that can be slid. */
    private int tabWidth(int count) {
        int room = getResources().getDisplayMetrics().widthPixels - look.dp(MENU + 4);
        return count > 5 ? room * 2 / 9 : Math.min(room / count, look.dp(108));
    }

    private void drawTop() {
        if (tabRow != null) {
            tabScroll = tabRow.getScrollX();
        }
        top.removeAllViews();
        FrameLayout holder = new FrameLayout(this);
        tabRow = new HorizontalScrollView(this);
        tabRow.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        View[] active = new View[1];
        for (Screen screen : game.tabs()) {
            boolean selected = screen == game.screen();
            int text = !selected ? look.quiet() : striped(screen) ? look.panelText() : look.textOn(teamOf(screen));
            LinearLayout inner = column();
            inner.setGravity(Gravity.CENTER);
            ImageView image = new ImageView(this);
            image.setImageResource(icon(screen));
            image.setColorFilter(text);
            inner.addView(image, new LinearLayout.LayoutParams(look.dp(24), look.dp(24)));
            TextView label = selected ? look.bold(title(screen), 13, text) : look.text(title(screen), 13, text);
            label.setSingleLine();
            inner.addView(label, new LinearLayout.LayoutParams(WRAP, WRAP));
            LinearLayout tab = column();
            tab.setPadding(look.dp(4), look.dp(4), look.dp(4), look.dp(4));
            tab.addView(inner, new LinearLayout.LayoutParams(MATCH, MATCH));
            if (selected) {  // it is one with the screen below it
                HorizontalScrollView slide = tabRow;
                tab.setBackground(striped(screen) ? look.stripes(() -> tab.getLeft() - slide.getScrollX() - tab.getHeight()) : new ColorDrawable(look.team(teamOf(screen))));
                look.roundTop(tab);
                if (striped(screen)) {
                    inner.setBackground(look.rounded(look.panel(), Look.CORNER - 4));
                }
            }
            tab.setSelected(selected);
            tab.setAlpha(game.busy ? 0.35f : 1);
            tab.setOnClickListener(view -> game.show(screen));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(tabWidth(game.tabs().size()), MATCH);
            params.topMargin = look.dp(4);
            row.addView(tab, params);
            if (selected) {
                active[0] = tab;
            }
        }
        row.setPadding(look.dp(4), 0, 0, 0);
        tabRow.addView(row, new FrameLayout.LayoutParams(WRAP, MATCH));
        holder.addView(tabRow, new FrameLayout.LayoutParams(MATCH, MATCH));
        TextView more = look.bold("›", 26, look.panelText()), less = look.bold("‹", 26, look.panelText());
        for (TextView hint : new TextView[]{more, less}) {
            hint.setBackgroundColor(barColor());
            hint.setPadding(look.dp(3), 0, look.dp(3), look.dp(4));
            hint.setVisibility(View.GONE);
        }
        holder.addView(less, new FrameLayout.LayoutParams(WRAP, MATCH, Gravity.START));
        holder.addView(more, new FrameLayout.LayoutParams(WRAP, MATCH, Gravity.END));
        HorizontalScrollView thisRow = tabRow;
        Runnable hints = () -> {
            more.setVisibility(thisRow.canScrollHorizontally(1) ? View.VISIBLE : View.GONE);
            less.setVisibility(thisRow.canScrollHorizontally(-1) ? View.VISIBLE : View.GONE);
        };
        more.setOnClickListener(view -> thisRow.smoothScrollBy(look.dp(120), 0));
        less.setOnClickListener(view -> thisRow.smoothScrollBy(-look.dp(120), 0));
        tabRow.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            hints.run();
            if (active[0] != null) {
                active[0].invalidate();  // its stripes have to stay in line with the screen
            }
        });
        tabRow.post(() -> {
            thisRow.scrollTo(tabScroll, 0);
            if (active[0] != null) {
                int left = active[0].getLeft() - look.dp(28), right = active[0].getRight() + look.dp(28);
                if (left < thisRow.getScrollX()) {
                    thisRow.scrollTo(Math.max(0, left), 0);
                } else if (right > thisRow.getScrollX() + thisRow.getWidth()) {
                    thisRow.scrollTo(right - thisRow.getWidth(), 0);
                }
            }
            hints.run();
        });
        top.addView(holder, new LinearLayout.LayoutParams(0, MATCH, 1));
        ImageView menu = new ImageView(this);
        menu.setImageResource(R.drawable.ic_menu);
        menu.setColorFilter(look.panelText());
        menu.setContentDescription(getString(R.string.menu));
        menu.setPadding(look.dp(14), look.dp(14), look.dp(14), look.dp(14));
        menu.setOnClickListener(view -> showSettings());
        top.addView(menu, new LinearLayout.LayoutParams(look.dp(MENU), look.dp(MENU)));
    }

    // --- screens ---

    /** Puts a screen together: background, content in the middle, one large button at the bottom (section 3). */
    private final class Page {
        final FrameLayout view = new FrameLayout(MainActivity.this);
        final LinearLayout body = column(), footer = column();
        private TextView second;
        final int color, team;
        final boolean stripes;

        Page(Screen screen) {
            stripes = striped(screen);
            team = teamOf(screen);
            color = stripes ? look.panelText() : look.textOn(team);
            view.setBackground(stripes ? look.stripes() : null);
            if (!stripes) {
                view.setBackgroundColor(look.team(team));
            }
            body.setGravity(Gravity.CENTER);
            body.setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
            ScrollView scroll = new ScrollView(MainActivity.this);
            scroll.setFillViewport(true);
            LinearLayout outer = column();
            outer.setGravity(Gravity.CENTER);
            outer.setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
            if (stripes) {
                body.setBackground(look.rounded(look.panel(), Look.CORNER));
            }
            outer.addView(body, stripes ? new LinearLayout.LayoutParams(MATCH, WRAP) : new LinearLayout.LayoutParams(MATCH, 0, 1));
            if (!stripes) {
                outer.addView(footer, new LinearLayout.LayoutParams(MATCH, WRAP));
            }
            for (LinearLayout part : new LinearLayout[]{body, footer, outer}) {  // what swells may go over the edge
                part.setClipChildren(false);
                part.setClipToPadding(false);
            }
            scroll.addView(outer, new FrameLayout.LayoutParams(MATCH, MATCH));
            view.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
        }

        TextView text(CharSequence value, float size, int top) {
            TextView text = look.text(value, size, color);
            body.addView(text, gap(MATCH, WRAP, top));
            return text;
        }

        TextView bold(CharSequence value, float size, int top) {
            TextView text = look.bold(value, size, color);
            body.addView(text, gap(MATCH, WRAP, top));
            return text;
        }

        void symbol(Screen screen, int size) {
            ImageView image = new ImageView(MainActivity.this);
            image.setImageResource(icon(screen));
            image.setColorFilter(color);
            LinearLayout.LayoutParams params = gap(look.dp(size), look.dp(size), 0);
            params.gravity = Gravity.CENTER;
            body.addView(image, params);
        }

        void number(int value, int label) {
            TextView number = bold(String.valueOf(value), 150, 0);
            number.setIncludeFontPadding(false);
            look.oneLine(number, 150);
            if (swellSince != 0 && Motion.allowed() && SystemClock.uptimeMillis() - swellSince < SWELL_MS) {
                number.setScaleX(1.14f);
                number.setScaleY(1.14f);
                number.animate().scaleX(1).scaleY(1).setDuration(SWELL_MS);
            }
            bold(getString(label), 24, 0);
        }

        void button(CharSequence label, Runnable action) {
            body.addView(onPage(MainActivity.this.button(label, action)), gap(MATCH, WRAP, 16));
        }

        /** The one large button, at the bottom, near the thumb. */
        TextView mainButton(CharSequence label, Runnable action) {
            TextView button = onPage(MainActivity.this.button(label, action));
            footer.addView(button, second == null ? -1 : footer.indexOfChild(second), gap(MATCH, WRAP, 16));
            return button;
        }

        private TextView onPage(TextView button) {
            if (!stripes) {
                look.buttonOnTeam(button, team);
            }
            return button;
        }

        /** Below the one large button, and quieter. */
        void secondButton(CharSequence label, Runnable action) {
            second = MainActivity.this.button(label, action);
            look.secondButton(second, team);
            footer.addView(second, gap(MATCH, WRAP, 8));
        }

        /** Between the large button and the quieter one. */
        void note(String value) {
            footer.addView(look.text(value, 17, color), gap(MATCH, WRAP, 16));
        }

        void huntingMode() {
            if (game.canDim()) {
                secondButton(TextUtils.concat(look.drawing(R.drawable.ic_moon), " ", getString(R.string.hunting_mode)), MainActivity.this::startHuntingMode);
            }
        }

        /** On a panel: what it is, what is chosen, and an arrow because it opens something. */
        void setting(String label, String value, Runnable action) {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
            row.setBackground(look.buttonFill());
            row.addView(look.text(label, 17, color));
            TextView chosen = look.text(value, 17, look.quiet());
            chosen.setGravity(Gravity.END);
            chosen.setSingleLine();
            chosen.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            chosen.setPadding(look.dp(16), 0, look.dp(8), 0);
            row.addView(chosen, new LinearLayout.LayoutParams(0, WRAP, 1));
            row.addView(look.bold("›", 22, color));
            row.setOnClickListener(view -> action.run());
            body.addView(row, gap(MATCH, WRAP, 16));
        }

        void teamAnimal() {
            text(animal(game.team), 60, 0);
        }

        void row(CharSequence label, CharSequence value, Runnable less, Runnable more) {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = look.text(label, 17, color);
            name.setGravity(Gravity.START);
            row.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1));
            if (less != null) {
                row.addView(step("–", less));
            }
            TextView shown = look.bold(value, 18, color);
            shown.setMinWidth(look.dp(74));
            row.addView(shown);
            if (more != null) {
                row.addView(step("+", more));
            }
            body.addView(row, gap(MATCH, WRAP, 8));
        }

        /** On a panel, quieter than the others. */
        void quietButton(CharSequence label, Runnable action) {
            TextView quiet = MainActivity.this.button(label, action);
            quiet.setTextSize(16);
            quiet.setTextColor(look.quiet());
            quiet.setBackground(null);
            body.addView(quiet, gap(MATCH, WRAP, 0));
        }

        private View step(String sign, Runnable action) {
            TextView step = MainActivity.this.button(sign, action);
            step.setTextSize(24);
            step.setPadding(look.dp(16), look.dp(4), look.dp(16), look.dp(6));
            return step;
        }
    }

    private View build(Screen screen) {
        Page page = new Page(screen);
        if (game.busy && screen == game.screen()) {
            page.body.addView(new Motion(this, 290, 90, Motion.LOOP, () -> since(busySince), this::seen,
                    Motion.phones(pieces(page.color, game.team), () -> linkedSince == 0 ? -1 : since(linkedSince))), gap(MATCH, look.dp(100), 0));
            page.bold(getString(game.asking ? R.string.asking : R.string.talking), 26, 16);
            page.mainButton(getString(R.string.stop), game::stopTalking);
            return page.view;
        }
        switch (screen) {
            case JOIN: join(page); break;
            case CHECK: check(page); break;
            case GAME: masterGame(page); break;
            case CARDS: masterCards(page); break;
            case TEAMS: masterTeams(page); break;
            case RESULT: masterResult(page); break;
            case TEAM: team(page); break;
            case HAND_OUT: handOut(page); break;
            case RECEIVE: receive(page); break;
            case HUNT: hunt(page); break;
        }
        return page.view;
    }

    private void join(Page page) {
        page.symbol(Screen.JOIN, 84);
        if (game.gameNearby) {
            page.bold(getString(R.string.nearby), 24, 16);
            StringBuilder teams = new StringBuilder();
            for (int team : game.teamsNearby) {
                teams.append(teams.length() > 0 ? ", " : "").append(teamName(team));
            }
            page.text(teams.length() > 0 ? getString(R.string.nearby_ready, teams) : getString(R.string.nearby_none), 19, 8);
        }
        page.text(getString(R.string.join_hint), 20, 16);
        page.mainButton(getString(R.string.join_game), this::openCamera);
        List<Game.Kept> again = game.toHandInAgain();
        for (Game.Kept last : again) {
            page.note(getString(R.string.last_game, last.tokens()) + (again.size() > 1 ? " (" + teamColor(last.team) + ")" : ""));
            page.secondButton(getString(R.string.hand_in_again), () -> game.handInAgain(last));
        }
    }

    private void check(Page page) {
        if (game.checked == null) {
            page.symbol(Screen.CHECK, 84);
            page.text(getString(R.string.hold_card), 24, 24);
            return;
        }
        if (game.checked == Ports.What.NOT_GAME) {
            page.bold("?", 90, 0);
            page.bold(getString(R.string.checked_not_game), 26, 8);
            return;
        }
        if (game.checked == Ports.What.OTHER_GAME) {
            page.bold("?", 90, 0);
            page.bold(getString(R.string.msg_other_game), 26, 8);
            return;
        }
        if (game.checked == Ports.What.COPY) {
            page.bold("✕", 90, 0);
            page.bold(getString(game.role == Role.MASTER ? R.string.checked_copy : R.string.msg_copied), 28, 8);
            return;
        }
        page.text(animal(game.checkedTeam), 120, 0);
        page.bold(teamName(game.checkedTeam), 30, 4);
        page.text(getString(game.checked == Ports.What.TOKEN ? R.string.checked_token : R.string.checked_empty), 24, 8);
        Screen take = game.takeChecked();
        if (take != null) {
            page.mainButton(getString(take == Screen.HUNT ? R.string.capture_this : R.string.take_this), () -> game.show(take));
        }
    }

    private String shown(String link) {
        return link.isEmpty() ? getString(R.string.no_link) : link.replaceFirst("(?i)^https://", "");
    }

    private boolean over() {
        return game.phase() == Phase.OVER;
    }

    private void countdown(Page page) {
        page.bold(getString(R.string.starts_at, clockTime(game.startAt)), 24, 0);
        if (game.lastSeconds() > 0) {
            lastSeconds(page);
            return;
        }
        TextView left = page.bold("", 100, 0);
        left.setIncludeFontPadding(false);
        look.oneLine(left, 100);
        View bar = new View(this);
        bar.setBackground(look.timeLeft(() -> game.timeLeft() / (double) BAR_MS, page.color));
        LinearLayout.LayoutParams place = gap(look.dp(240), look.dp(8), 8);
        place.gravity = Gravity.CENTER;
        page.body.addView(bar, place);
        everySecond.add(() -> {
            if (game.lastSeconds() > 0) {
                changed();
                return;
            }
            left.setText(duration(game.timeLeft()));
            bar.setVisibility(game.timeLeft() < BAR_MS ? View.VISIBLE : View.INVISIBLE);
            bar.invalidate();
        });
    }

    /** From here a bar shows the time until the start. */
    private static final long BAR_MS = 600_000;

    /** Only the number, in a ring that runs empty (G92). */
    private void lastSeconds(Page page) {
        FrameLayout both = new FrameLayout(this);
        Motion ring = new Motion(this, 250, 250, Motion.LOOP, () -> 0, this::seen, Motion.ring(page.color, () -> Math.max(0, game.startAt - game.now()) / 1000.0));
        both.addView(ring, new FrameLayout.LayoutParams(MATCH, MATCH));
        TextView number = look.bold("", 130, page.color);  // in dp below: the ring doesn't grow with the letters of the phone
        number.setIncludeFontPadding(false);
        both.addView(number, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
        page.body.addView(both, gap(MATCH, look.dp(250), 16));
        int[] last = {0};
        everySecond.add(() -> {
            int seconds = game.lastSeconds();
            if (seconds == 0 || seconds == last[0]) {
                return;
            }
            last[0] = seconds;
            number.setText(String.valueOf(seconds));
            number.setTextSize(TypedValue.COMPLEX_UNIT_DIP, seconds == 10 ? 108 : 130);  // within the ring
            if (Motion.allowed()) {
                number.setScaleX(1.16f);
                number.setScaleY(1.16f);
                number.animate().scaleX(1).scaleY(1).setDuration(SWELL_MS);
            }
            ring.invalidate();
        });
    }

    /** The team's animal jumps forward, or the star of the Game Master (G93). */
    private void start(Page page) {
        startShown = true;
        page.body.setOnClickListener(view -> {  // it makes nobody wait (G88)
            startedSince = 0;
            changed();
        });
        FrameLayout both = new FrameLayout(this);
        both.addView(new Motion(this, 250, 250, 0.5f, () -> since(startedSince), this::seen, Motion.burst(page.color)),
                new FrameLayout.LayoutParams(MATCH, MATCH));
        TextView animal = look.text(game.team > 0 ? animal(game.team) : "★", 130, page.color);
        animal.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 130);
        both.addView(animal, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
        if (since(startedSince) < 0.1 && Motion.allowed()) {
            animal.setScaleX(0.3f);
            animal.setScaleY(0.3f);
            animal.animate().scaleX(1).scaleY(1).setDuration(350).setInterpolator(new OvershootInterpolator());
        }
        page.body.addView(both, gap(MATCH, look.dp(250), 0));
        look.oneLine(page.bold(getString(R.string.go), 76, 0), 76);
    }

    private void hunt(Page page) {
        if (starting()) {
            start(page);
            return;
        }
        if (game.countsDown()) {
            countdown(page);
            return;
        }
        page.number(game.held, R.string.tokens_held);
        if (over()) {
            page.bold(game.held > 0 ? getString(R.string.go_to_leader, game.held) : getString(R.string.done_back), 22, 16);
        } else {
            page.text(getString(R.string.hold_card), 19, 8);
        }
        page.huntingMode();
        if (game.held > 0) {
            page.mainButton(getString(game.leads() ? R.string.add_to_team : R.string.hand_in_leader), game::handInHeld);
        }
    }

    private void receive(Page page) {
        boolean receiver = game.role == Role.RECEIVER;
        if (receiver && starting()) {
            start(page);
            return;
        }
        if (game.countsDown()) {
            countdown(page);
            return;
        }
        page.number(game.received, R.string.tokens_received);
        if (over() && game.handedInAll) {
            page.bold(getString(R.string.all_handed_in), 22, 16);
        } else if (receiver && !over()) {
            page.text(getString(R.string.hold_card), 19, 8);
            page.huntingMode();
        } else if (!receiver) {
            page.text(getString(game.receiving() ? R.string.receiving_hint
                    : R.string.msg_bluetooth_off), 20, 16);
        }
        if (over() && !game.handedInAll) {
            page.mainButton(getString(R.string.hand_in_master), game::handInReceived);
        }
        TextView score = page.text(getString(game.sendScore ? R.string.score_sent : R.string.score_off), 14, 16);
        score.setAlpha(0.8f);
    }

    private void handOut(Page page) {
        if (!over() && !game.started && !game.countsDown()) {
            page.symbol(Screen.HAND_OUT, 40);
        }
        if (over()) {
            page.number(game.handedOut, R.string.tokens_out);
            page.bold(getString(R.string.collect_cards, game.myCards), 22, 16);
        } else if (game.started) {
            page.number(game.limit > 0 ? game.limit - game.handedOut : game.handedOut,
                    game.limit > 0 ? R.string.tokens_left : R.string.tokens_out);
            page.text(getString(R.string.hold_empty), 19, 8);
            page.huntingMode();
        } else if (game.phase() == Phase.BEFORE) {
            countdown(page);
            page.mainButton(getString(R.string.start_now), () -> confirm(getString(R.string.confirm_early, clockTime(game.startAt)),
                    getString(R.string.start_now), game::start));
        } else {
            page.bold(getString(R.string.its_time), 30, 16);
            if (!game.delayed) {  // above it: Start comes where the thumb already is (G93)
                page.mainButton(getString(R.string.wait), game::waitForStart);
            }
            TextView start = page.mainButton(getString(game.delayed ? R.string.start_now : R.string.start), game::start);
            if (startedSince != 0 && since(startedSince) < 3 && !game.delayed && Motion.allowed()) {  // it swells twice (G93)
                ValueAnimator swell = ValueAnimator.ofFloat(0, 3);
                swell.setInterpolator(null);
                swell.addUpdateListener(at -> {
                    float size = 1 + 0.05f * Math.max(0, (float) Math.sin((Float) at.getAnimatedValue() * 2 * Math.PI / 1.5));
                    start.setScaleX(size);
                    start.setScaleY(size);
                });
                swell.setDuration(3000).start();
                swell.setCurrentPlayTime(SystemClock.uptimeMillis() - startedSince);
            }
        }
    }

    private void team(Page page) {
        page.teamAnimal();
        page.bold(teamName(game.team), 28, 0);
        if (game.kind == Kind.UNDECIDED) {
            page.text(getString(R.string.choose_kind), 22, 16);
            page.button(getString(R.string.we_hunted), () -> chooseKind(Kind.HUNTED, R.string.we_hunted));
            page.button(getString(R.string.we_hunters), () -> chooseKind(Kind.HUNTERS, R.string.we_hunters));
            return;
        }
        boolean hunted = game.kind == Kind.HUNTED;
        if (game.replaced) {  // no more codes (G47)
            page.bold("✕ " + getString(R.string.msg_replaced), 24, 16);
            return;
        }
        page.text(getString(hunted ? R.string.we_hunted : R.string.we_hunters), 20, 4);
        if (hunted) {
            page.button(getString(R.string.add_receiver), () -> showCode(Role.RECEIVER, game.team));
            page.button(getString(game.addingCards ? R.string.add_cards_stop : R.string.add_cards), () -> {
                game.addingCards = !game.addingCards;
                game.changed();
            });
            page.text(game.addingCards ? getString(R.string.hold_card) + "\n" + getString(R.string.cards_count, game.myCards)
                    : getString(R.string.cards_count, game.myCards), 18, 12);
            if (!over() && game.myCards == 0 && !game.addingCards) {
                page.text("! " + getString(R.string.missing_cards), 16, 8);
            }
        } else {
            page.button(getString(R.string.add_hunters), () -> showCode(Role.HUNTER, game.team));
            page.button((game.alsoHunts ? "☑ " : "☐ ") + getString(R.string.i_hunt_too), () -> game.setAlsoHunts(!game.alsoHunts));
        }
        if (game.canTell()) {
            page.secondButton(getString(R.string.tell_master), game::tellMaster);
        }
        if (game.canChangeKind()) {
            page.secondButton(getString(R.string.change_kind), () -> chooseKind(hunted ? Kind.HUNTERS : Kind.HUNTED,
                    hunted ? R.string.we_hunters : R.string.we_hunted));
        }
    }

    private void chooseKind(Kind kind, int label) {
        String text = getString(game.phase() == Phase.BEFORE ? R.string.confirm_kind : R.string.confirm_kind_fixed);
        if (game.kind != Kind.UNDECIDED) {
            text = getString(kind == Kind.HUNTED ? R.string.change_to_hunted : R.string.change_to_hunters) + "\n\n" + text;
        }
        confirm(text, getString(label), getString(R.string.cancel), () -> {
            game.chooseKind(kind);
            if (game.kind == kind && game.canTell()) {
                confirm(getString(R.string.tell_why), getString(R.string.tell_master), getString(R.string.later), game::tellMaster);
            }
        });
    }

    private void masterGame(Page page) {
        if (game.configured) {
            if (starting()) {
                start(page);
            } else if (game.countsDown()) {
                countdown(page);
            } else {
                TextView left = page.bold("", 64, 0);
                left.setTextSize(over() ? 38 : 64);
                everySecond.add(() -> left.setText(over() ? getString(R.string.game_over) : duration(game.timeLeft())));
                page.text(over() ? "" : getString(game.phase() == Phase.BEFORE ? R.string.until_start : R.string.time_left), 18, 0);
                progress(page);
            }
            page.text(game.countJoined() + " / " + game.teamCount + " " + getString(R.string.teams_joined), 17, 24);
            teamsJoined(page);
            page.setting(getString(R.string.lost_found), shown(game.link), this::editLink);
            return;
        }
        page.text(getString(R.string.key), 17, 0);
        page.button(getString(game.newKey ? R.string.key_new : R.string.key_last), () -> {
            game.newKey = !game.newKey;
            game.changed();
        });
        page.row(getString(R.string.team_count), String.valueOf(game.teamCount), () -> game.setTeamCount(game.teamCount - 1),
                () -> game.setTeamCount(game.teamCount + 1));
        page.text(getString(R.string.animals), 14, 8);
        for (int i = 1; i <= game.teamCount; i++) {
            int which = i;
            Kind set = game.teams[i].set;
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            TextView team = look.text(animal(i), 28, look.textOn(i));
            team.setBackground(look.rounded(look.team(i), Look.CORNER));
            team.setContentDescription(teamName(i));
            team.setOnClickListener(view -> game.nextAnimal(which));
            line.addView(team, new LinearLayout.LayoutParams(look.dp(62), look.dp(54)));
            TextView kind = button(getString(set == Kind.UNDECIDED ? R.string.kind_leader : set == Kind.HUNTED ? R.string.kind_hunted
                    : R.string.kind_hunters), () -> game.nextKind(which));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, WRAP, 1);
            params.leftMargin = look.dp(8);
            line.addView(kind, params);
            page.body.addView(line, gap(MATCH, WRAP, 8));
        }
        page.row(getString(R.string.limit), game.limit == 0 ? getString(R.string.unlimited) : String.valueOf(game.limit), () -> {
            game.limit = Math.max(0, game.limit - 10);
            game.changed();
        }, () -> {
            game.limit += 10;
            game.changed();
        });
        page.row(getString(R.string.start_time), clockTime(game.startAt), () -> game.moveStart(-5), () -> game.moveStart(5));
        page.row(getString(R.string.end_time), clockTime(game.endAt), () -> game.moveEnd(-5), () -> game.moveEnd(5));
        page.setting(getString(R.string.lost_found), shown(game.link), this::editLink);
        page.button(getString(R.string.game_ready), game::ready);
    }

    /** How far the game is, between the times at which it starts and ends. */
    private void progress(Page page) {
        View bar = new View(this);
        bar.setBackground(look.progress(() -> over() ? 1 : game.phase() == Phase.BEFORE ? 0
                : 1 - game.timeLeft() / (double) Math.max(1, game.endAt - game.startAt)));
        bar.setContentDescription(getString(R.string.start_end, clockTime(game.startAt), clockTime(game.endAt)));
        page.body.addView(bar, gap(MATCH, look.dp(10), 16));
        everySecond.add(bar::invalidate);
        LinearLayout ends = new LinearLayout(this);
        TextView start = look.text(clockTime(game.startAt), 16, look.panelText());
        start.setGravity(Gravity.START);
        ends.addView(start, new LinearLayout.LayoutParams(0, WRAP, 1));
        ends.addView(look.text(clockTime(game.endAt), 16, look.panelText()));
        page.body.addView(ends, gap(MATCH, WRAP, 4));
    }

    /** All teams in one row. A team that hasn't joined yet is grey. */
    private void teamsJoined(Page page) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        int room = getResources().getDisplayMetrics().widthPixels - look.dp(4 * 16 + 6 * 8);
        for (int i = 1; i <= game.teamCount; i++) {
            boolean joined = game.teams[i].joined;
            TextView team = look.text(animal(i), 23, joined ? look.textOn(i) : look.quiet());
            team.setBackground(joined ? look.rounded(look.team(i), 8) : look.buttonFill());
            team.setAlpha(joined ? 1 : 0.6f);
            team.setContentDescription(teamName(i) + (joined ? ", " + getString(R.string.joined) : ""));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Math.min(look.dp(38), room / Game.MAX_TEAMS), look.dp(38));
            params.leftMargin = look.dp(i > 1 ? 8 : 0);
            row.addView(team, params);
        }
        page.body.addView(row, gap(MATCH, WRAP, 8));
    }

    private void masterCards(Page page) {
        boolean restore = game.cardMode == Game.CardMode.RESTORE;
        page.symbol(Screen.CARDS, 40);
        if (game.clearing()) {
            if (game.clearingTeam > 0) {
                page.text(animal(game.clearingTeam), 72, 8);
            }
            if (game.clearingSure) {
                page.bold(getString(R.string.clear_again), 24, 8);
            } else {
                page.bold(game.overwriting ? getString(R.string.clear_reused)
                        : getString(R.string.clear_real, teamName(game.clearingTeam)), 24, 8);
                page.button(getString(game.overwriting ? R.string.overwrite : R.string.clear), () -> game.clearAnyway(true));
            }
            page.button(getString(R.string.no), () -> game.clearAnyway(false));
            return;
        }
        page.number(restore ? game.restored : game.prepared, restore ? R.string.restored : R.string.prepared);
        page.text(getString(R.string.hold_card), 20, 16);
        page.button((restore ? "○ " : "● ") + getString(R.string.mode_prepare), () -> game.setCardMode(Game.CardMode.PREPARE));
        page.button((restore ? "● " : "○ ") + getString(R.string.mode_restore), () -> {
            if (!restore) {
                confirm(getString(R.string.confirm_restore), getString(R.string.mode_restore),
                        () -> game.setCardMode(Game.CardMode.RESTORE));
            }
        });
        if (restore) {
            page.text(getString(R.string.cards_out, game.cardsOut), 18, 24);
        }
        if (game.canLoseCards()) {
            page.quietButton(getString(R.string.cards_lost), () -> confirm(getString(R.string.confirm_lost, game.cardsOut),
                    getString(R.string.cards_lost), game::cardsLost));
        }
    }

    private void masterTeams(Page page) {
        if (!game.configured) {
            page.text(getString(R.string.help_game), 18, 0);
            return;
        }
        if (game.oneKind()) {
            page.bold("! " + getString(R.string.msg_one_kind), 16, 0);
        }
        for (int i = 1; i <= game.teamCount; i++) {
            Game.Team team = game.teams[i];
            int which = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(look.dp(16), look.dp(8), look.dp(16), look.dp(8));
            row.setBackground(look.rounded(look.team(i), Look.CORNER));
            row.addView(look.text(animal(i), 26, look.textOn(i)));
            LinearLayout words = column();
            TextView name = look.bold(teamName(i) + (game.leading && game.team == i ? "  ★" : ""), 17, look.textOn(i));
            name.setGravity(Gravity.START);
            String kind = team.kind == Kind.UNDECIDED ? "" : getString(team.kind == Kind.HUNTED ? R.string.kind_hunted : R.string.kind_hunters);
            if (team.changed()) {  // G83
                kind = getString(R.string.kind_changed, kind, getString(team.set == Kind.HUNTED ? R.string.kind_hunted : R.string.kind_hunters));
            } else if (team.notConfirmed()) {
                kind = getString(R.string.kind_not_confirmed, kind);
            }
            String state = team.closed ? getString(R.string.closed) + ": " + team.tokens
                    : team.handedIn() ? getString(R.string.handed_in) + ": " + team.tokens
                    : over() && team.halfway() ? getString(R.string.phones, team.phones, team.phones - team.finished)
                    : getString(team.joined ? R.string.joined : R.string.not_joined);
            if (team.plays() || !kind.isEmpty()) {
                state += ", " + (kind.isEmpty() ? getString(R.string.kind_unknown) : kind);
            }
            TextView detail = look.text(state, 14, look.textOn(i));
            detail.setGravity(Gravity.START);
            words.addView(name);
            words.addView(detail);
            words.setPadding(look.dp(8), 0, 0, 0);
            row.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
            row.addView(look.bold(team.handedIn() || (team.joined && !over()) ? "✓" : "", 24, look.textOn(i)));
            row.setOnClickListener(view -> teamTapped(which));
            page.body.addView(row, gap(MATCH, WRAP, 8));
        }
        if (over()) {
            if (game.masterReceiving) {
                page.text(getString(R.string.receiving_master), 16, 16);
            }
            page.button(getString(game.masterReceiving ? R.string.receive_off : R.string.receive_on),
                    () -> game.setMasterReceiving(!game.masterReceiving));
        }
    }

    private void teamTapped(int which) {
        LinearLayout panel = panel();
        TextView title = look.bold(TextUtils.concat(animal(which), "  ", teamName(which)), 22, look.panelText());
        panel.addView(title);
        if (game.canClose(which)) {
            int busy = game.teams[which].phones - game.teams[which].finished;
            panel.addView(button(getString(R.string.close_team), () -> confirm(busy > 0 ? getString(R.string.confirm_close, busy) : getString(R.string.confirm_close_none),
                    getString(R.string.close_team), () -> game.closeTeam(which))), gap(MATCH, WRAP, 16));
        }
        if (game.teams[which].joined) {
            panel.addView(button(getString(R.string.replace_leader), () -> confirm(getString(R.string.confirm_replace, teamName(which))
                            + "\n\n" + getString(R.string.msg_leader_replaced),
                    getString(R.string.replace_leader), () -> {
                        game.replaceLeader(which);
                        showCode(Role.LEADER, which);
                    })), gap(MATCH, WRAP, 16));
        } else {
            panel.addView(button(getString(R.string.show_code), () -> showCode(Role.LEADER, which)), gap(MATCH, WRAP, 16));
            if (!game.leading) {
                panel.addView(button(getString(R.string.lead_myself), () -> {
                    closeOverlay();
                    game.lead(which);
                }), gap(MATCH, WRAP, 8));
            }
        }
        panel.addView(button(getString(R.string.close), this::closeOverlay), gap(MATCH, WRAP, 8));
        openOverlay(panel);
    }

    private void masterResult(Page page) {
        boolean both = !game.ranking(Kind.HUNTED).isEmpty() && !game.ranking(Kind.HUNTERS).isEmpty();
        if (!game.complete()) {
            page.bold("! " + getString(R.string.msg_not_complete), 16, 0);
        }
        if (both) {
            look.oneLine(page.bold(getString(R.string.total_hunted) + " " + game.total(Kind.HUNTED) + "  –  " + getString(R.string.total_hunters)
                    + " " + game.total(Kind.HUNTERS), 24, 10), 24);
        }
        for (Kind kind : new Kind[]{Kind.HUNTED, Kind.HUNTERS}) {
            List<Game.Rank> ranks = game.ranking(kind);
            if (ranks.isEmpty()) {
                continue;
            }
            page.bold(getString(kind == Kind.HUNTED ? R.string.best_hunted : R.string.best_hunters), 19, 16);
            for (Game.Rank rank : ranks) {
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(look.dp(16), look.dp(8), look.dp(16), look.dp(8));
                row.setBackground(look.rounded(look.team(rank.team), Look.CORNER));
                int color = look.textOn(rank.team), size = rank.place == 1 ? 22 : 18;
                row.addView(look.bold(TextUtils.concat(rank.place + " ", animal(rank.team), " "), size, color));
                TextView name = look.bold(teamName(rank.team), size, color);
                name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                look.oneLine(name, size);
                row.addView(name, new LinearLayout.LayoutParams(0, MATCH, 1));
                row.addView(look.bold(" " + rank.tokens, size + 2, color));
                page.body.addView(row, gap(MATCH, WRAP, 8));
            }
        }
        StringBuilder unknown = new StringBuilder();
        for (int team : game.unknownTeams()) {
            unknown.append(unknown.length() > 0 ? ", " : "").append(teamName(team));
        }
        if (unknown.length() > 0) {
            page.text(getString(R.string.nothing_handed_in, unknown), 17, 16);
        }
    }

    // --- lost and found ---

    /** One address for all cards that are prepared from now on (G62). */
    private void editLink() {
        LinearLayout panel = panel();
        panel.addView(look.bold(getString(R.string.lost_found), 22, look.panelText()));
        panel.addView(look.text(getString(R.string.lost_found_why), 17, look.panelText()), gap(MATCH, WRAP, 8));
        EditText field = new EditText(this);
        look.write(field);
        field.setSingleLine();
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        field.setTextSize(19);
        field.setTextColor(look.panelText());
        field.setHint("example.org/ctf");
        field.setHintTextColor(Color.GRAY);
        field.setText(game.link.replaceFirst("(?i)^https://", ""));
        panel.addView(field, gap(MATCH, WRAP, 8));
        TextView room = look.text("", 15, look.panelText());
        panel.addView(room, gap(MATCH, WRAP, 4));
        Runnable count = () -> {
            int left = Link.left(field.getText().toString());
            room.setText(left < 0 ? "! " + getString(R.string.link_too_long, -left) : getString(R.string.link_left, left));
        };
        count.run();
        field.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int before, int after) { }

            public void onTextChanged(CharSequence text, int start, int before, int after) { }

            public void afterTextChanged(android.text.Editable text) {
                count.run();
            }
        });
        panel.addView(look.bold("! " + getString(R.string.link_public), 15, look.panelText()), gap(MATCH, WRAP, 8));
        panel.addView(button(getString(R.string.save), () -> {
            Link.Problem problem = game.setLink(field.getText().toString());
            if (problem == Link.Problem.NONE) {
                closeOverlay();
            } else if (problem != Link.Problem.TOO_LONG) {
                room.setText("! " + getString(problem == Link.Problem.NOT_HTTPS ? R.string.link_https : R.string.link_wrong));
            }
        }), gap(MATCH, WRAP, 16));
        panel.addView(button(getString(R.string.close), this::closeOverlay), gap(MATCH, WRAP, 8));
        openOverlay(panel);
    }

    // --- hunting mode ---

    private boolean nightShown;

    private void startHuntingMode() {
        if (settings.getBoolean("explained_hunting", false)) {
            game.setDimmed(true);
            return;
        }
        LinearLayout panel = panel();
        panel.addView(look.bold(TextUtils.concat(look.drawing(R.drawable.ic_moon), " ", getString(R.string.hunting_mode)), 22, look.panelText()));
        TextView why = look.text(getString(R.string.hunting_why), 18, look.panelText());
        why.setGravity(Gravity.START);
        panel.addView(why, gap(MATCH, WRAP, 8));
        panel.addView(button("OK", () -> {
            settings.edit().putBoolean("explained_hunting", true).apply();
            closeOverlay();
            game.setDimmed(true);
        }), gap(MATCH, WRAP, 16));
        panel.addView(button(getString(R.string.close), this::closeOverlay), gap(MATCH, WRAP, 8));
        openOverlay(panel);
    }

    private void brightness(boolean dim) {
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.screenBrightness = dim ? 0.01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(window);
    }

    /** Coming back from the lock screen, for example. */
    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && game.dimmed()) {
            showBars(false);
        }
    }

    private void showBars(boolean show) {
        if (Build.VERSION.SDK_INT < 30 || root.getWindowInsetsController() == null) {
            return;
        }
        if (show) {
            root.getWindowInsetsController().show(WindowInsets.Type.systemBars());
        } else {
            root.getWindowInsetsController().setSystemBarsBehavior(
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            root.getWindowInsetsController().hide(WindowInsets.Type.systemBars());
        }
    }

    /** Almost black, with only the number and the time (G56). */
    private void drawNight() {
        boolean on = game.dimmed();
        if (on != nightShown) {
            nightShown = on;
            brightness(on && overlay.getChildCount() == 0);
            showBars(!on);
            root.setBackgroundColor(on ? Color.BLACK : barColor());
            simulate.setAlpha(on ? 0.35f : 0.8f);
            nightSince = System.currentTimeMillis();
        }
        night.removeAllViews();
        night.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) {
            handler.removeCallbacks(leaveNight);
            if (otherTheme) {
                otherTheme = false;
                recreate();
            }
            return;
        }
        int color = Color.parseColor("#4A4A4A");
        int number = game.screen() == Screen.HUNT ? game.held : game.screen() == Screen.RECEIVE ? game.received
                : game.limit > 0 ? game.limit - game.handedOut : game.handedOut;
        LinearLayout middle = column();
        middle.setGravity(Gravity.CENTER);
        middle.addView(look.bold(String.valueOf(number), 110, color));
        TextView left = look.text("", 30, color);
        middle.addView(left);
        TextView hint = look.text(getString(R.string.hunting_back), 16, color);
        middle.addView(hint, gap(MATCH, WRAP, 24));
        everySecond.add(() -> {
            left.setText(duration(game.timeLeft()));
            hint.setVisibility(System.currentTimeMillis() - nightSince < HINT_MS ? View.VISIBLE : View.INVISIBLE);
        });
        night.setBackgroundColor(Color.BLACK);
        night.addView(middle, new FrameLayout.LayoutParams(MATCH, MATCH));
        night.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                handler.postDelayed(leaveNight, HOLD_MS);
            } else if (event.getActionMasked() != MotionEvent.ACTION_MOVE) {
                handler.removeCallbacks(leaveNight);  // let go, or a second finger: probably a pocket
            }
            return true;
        });
    }

    private long nightSince;

    private final Runnable leaveNight = () -> game.setDimmed(false);

    // --- strip and sheet ---

    private void drawSheet() {
        sheet.removeAllViews();
        int color = look.panelText();
        LinearLayout stripView = column();
        stripView.setBackgroundColor(barColor());
        stripView.setGravity(Gravity.CENTER_HORIZONTAL);
        View handle = new View(this);
        handle.setBackground(look.rounded(look.grey(), 3));
        LinearLayout.LayoutParams handlePlace = gap(look.dp(44), look.dp(5), 5);
        stripView.addView(handle, handlePlace);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(look.dp(16), 0, look.dp(16), 0);
        if (game.role != Role.NONE) {
            CharSequence symbol = game.team > 0 ? animal(game.team) : "★";
            if (game.team > 0) {
                TextView mark = look.text(symbol, 20, look.textOn(game.team));
                mark.setContentDescription(teamName(game.team));
                mark.setBackground(look.rounded(look.team(game.team), 8));
                mark.setPadding(look.dp(8), look.dp(1), look.dp(8), look.dp(1));
                line.addView(mark);
            } else {
                line.addView(look.bold(symbol, 20, color));
            }
            time = look.bold("", 20, color);
            time.setPadding(look.dp(16), 0, 0, 0);
            line.addView(time);
            TextView shown = time;
            everySecond.add(() -> {
                Phase phase = game.phase();
                boolean last = phase == Phase.RUNNING && game.timeLeft() <= 60_000;
                shown.setText(phase == Phase.NONE ? "" : phase == Phase.OVER ? getString(R.string.game_over)
                        : duration(game.timeLeft()) + (phase == Phase.BEFORE ? " " + getString(R.string.until_start) : ""));
                shown.setTextSize(last ? 26 : 20);
            });
        }
        line.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        StringBuilder signs = new StringBuilder();
        signs.append(game.nfc ? "" : "NFC ✕  ").append(game.bluetooth ? "" : "BT ✕  ");
        signs.append(game.battery < 30 ? "\uD83D\uDD0B " + game.battery + "%  " : "").append(game.unseen ? "●" : "");
        line.addView(look.bold(signs, 15, color));
        stripView.addView(line, new LinearLayout.LayoutParams(MATCH, 0, 1));
        strip = stripView;
        strip.setOnTouchListener(new StripTouch());
        sheet.addView(strip, new LinearLayout.LayoutParams(MATCH, look.dp(56)));
        if (sheetOpen) {
            sheet.addView(sheetContent(), new LinearLayout.LayoutParams(MATCH, WRAP));
        }
    }

    private final class StripTouch implements View.OnTouchListener {
        private float start;

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                start = event.getRawY();
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float up = start - event.getRawY();
                openSheet(Math.abs(up) < look.dp(16) ? !sheetOpen : up > 0);
            }
            return true;
        }
    }

    private void openSheet(boolean open) {
        sheetOpen = open;
        game.unseen = game.unseen && !open;
        changed();
        if (open) {
            sheet.post(() -> {
                sheet.setTranslationY(sheet.getHeight() - look.dp(56));
                sheet.animate().translationY(0).setDuration(180).start();
            });
        }
    }

    private void sheetLine(LinearLayout to, CharSequence text, boolean bold, int top) {
        TextView view = bold ? look.bold(text, 17, look.panelText()) : look.text(text, 16, look.panelText());
        view.setGravity(Gravity.START);
        to.addView(view, gap(MATCH, WRAP, top));
    }

    private String roleName() {
        String role = getString(getResources().getIdentifier("role_" + game.role.name().toLowerCase(Locale.ROOT), "string", getPackageName()));
        return game.leading ? role + " + " + getString(R.string.role_leader) : role;
    }

    private View sheetContent() {
        LinearLayout content = column();
        content.setPadding(look.dp(16), look.dp(8), look.dp(16), look.dp(16));
        content.setBackgroundColor(look.panel());
        if (game.role == Role.NONE) {
            sheetLine(content, getString(R.string.no_game), true, 6);
        } else {
            sheetLine(content, TextUtils.concat(roleName(), game.team > 0 ? TextUtils.concat("  ·  ", animal(game.team), " ", teamName(game.team)) : ""), true, 6);
            if (game.phase() != Phase.NONE) {
                sheetLine(content, getString(R.string.start_end, clockTime(game.startAt), clockTime(game.endAt)), false, 6);
            }
            if (game.role == Role.HUNTER || game.leads()) {
                sheetLine(content, getString(R.string.sheet_handed_in, game.handedIn), false, 6);
            }
        }
        if (!game.nfc) {
            sheetLine(content, "✕ " + getString(R.string.nfc_is_off), true, 10);
        }
        if (!game.bluetooth) {
            sheetLine(content, "✕ " + getString(R.string.bt_is_off), true, 10);
        }
        if (!game.nfc || !game.bluetooth) {
            content.addView(button(getString(R.string.fix), () -> {
                game.nfc = game.bluetooth = true;  // pretended: the real app opens the phone's settings
                game.changed();
            }), gap(MATCH, WRAP, 8));
        }
        sheetLine(content, getString(R.string.battery, game.battery), false, 10);
        if (game.role == Role.RECEIVER || (game.leads() && game.kind == Kind.HUNTERS)) {
            TextView send = look.text((game.sendScore ? "☑ " : "☐ ") + getString(R.string.send_score), 17, look.panelText());
            send.setGravity(Gravity.START);
            send.setPadding(0, look.dp(8), 0, look.dp(8));
            send.setOnClickListener(view -> {
                game.sendScore = !game.sendScore;
                game.changed();
            });
            content.addView(send);
        }
        if (game.role != Role.NONE) {
            sheetLine(content, getString(R.string.events), true, 14);
            if (game.events.isEmpty()) {
                sheetLine(content, getString(R.string.no_events), false, 4);
            }
            for (Game.Event event : game.events.subList(0, Math.min(6, game.events.size()))) {
                sheetLine(content, clockTime(event.at) + "  " + text(event.message), false, 4);
            }
        }
        return content;
    }

    // --- messages ---

    private String text(Message message) {
        int id = getResources().getIdentifier("msg_" + message.key.name().toLowerCase(Locale.ROOT), "string", getPackageName());
        return getString(id, message.team > 0 ? teamName(message.team) : "", message.number);
    }

    private void drawMessage() {
        countMessage();
        messageBar = null;
        messages.removeAllViews();
        Message message = game.message;
        if (message == null) {
            return;
        }
        LinearLayout panel = column();
        panel.setGravity(Gravity.CENTER);
        panel.setBackground(look.edged(look.message(message.kind)));
        panel.setPadding(look.dp(24), look.dp(24), look.dp(24), look.dp(24));
        int color = look.messageText();
        String sign = message.kind == Message.Kind.SUCCESS ? "✓" : message.kind == Message.Kind.WARNING ? "!" : "✕";
        String word = getString(message.kind == Message.Kind.SUCCESS ? R.string.success : message.kind == Message.Kind.WARNING
                ? R.string.warning : R.string.error);
        panel.addView(sign(message, look.bold(sign, 54, color)), gap(MATCH, WRAP, 0));
        panel.addView(look.bold(word, 17, color));
        panel.addView(look.bold(text(message), 24, color), gap(MATCH, WRAP, 8));
        if (message.team > 0) {
            TextView team = look.text(animal(message.team), 44, look.textOn(message.team));
            team.setBackground(look.rounded(look.team(message.team), Look.CORNER));
            team.setPadding(look.dp(16), look.dp(4), look.dp(16), look.dp(4));
            LinearLayout.LayoutParams params = gap(WRAP, WRAP, 8);
            params.gravity = Gravity.CENTER;
            panel.addView(team, params);
        }
        if (message.key == Message.Key.REFUSED || message.key == Message.Key.NO_ANSWER_AGAIN) {  // G72
            panel.addView(button(getString(R.string.scan_new), () -> {
                game.dismiss();
                openCamera();
            }), gap(MATCH, WRAP, 16));
        }
        if (message.seconds() > 0) {
            View bar = new View(this) {
                @Override
                protected void onDraw(Canvas canvas) {
                    if (counting) {
                        postInvalidateDelayed(50);
                    }
                }
            };
            bar.setBackground(look.timeLeft(() -> messagePart(message)));
            panel.addView(bar, gap(MATCH, look.dp(8), 24));
            messageBar = bar;
        }
        panel.setOnClickListener(view -> {
            // It can come from under another message, and then the second tap of two was not meant for it
            if (message.key != Message.Key.HALF || SystemClock.uptimeMillis() - shownSince > 500) {
                game.dismiss();
            }
        });
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER);
        params.leftMargin = params.rightMargin = look.dp(26);
        messages.addView(panel, params);
        if (fills(message) && since(messageSince) < Motion.JOINED) {
            Motion[] view = {null};
            view[0] = new Motion(this, 0, 0, Motion.JOINED, () -> since(messageSince), this::messageSeen,
                    Motion.joined(pieces(look.textOn(game.team), game.team), view, barColor()));
            view[0].setOnClickListener(tap -> {  // now the message, which nobody has read yet
                messageSince = SystemClock.uptimeMillis() - (long) (Motion.JOINED * 1000);
                view[0].setVisibility(View.GONE);
            });
            messages.addView(view[0], new FrameLayout.LayoutParams(MATCH, MATCH));
        }
    }

    /** What was just done moves in the place of the sign, and then the sign appears (G86). */
    private View sign(Message message, TextView sign) {
        boolean same = message.move == Message.Move.SAME_CARD, tokens = !same && !message.discs.isEmpty();
        if (game.dimmed() || (!same && !(tokens && Motion.allowed() && since(messageSince) < Motion.DONE))) {  // hunting mode covers it
            return sign;
        }
        Motion.Pieces pieces = pieces(look.messageText(), game.team);
        FrameLayout both = new FrameLayout(this);
        both.addView(sign, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
        sign.setVisibility(same ? View.INVISIBLE : View.VISIBLE);  // red, and the word below it, still say that it is wrong
        both.addView(new Motion(this, 240, 76, same ? Motion.LOOP : Motion.DONE, () -> since(messageSince), this::messageSeen,
                same ? Motion.sameCard(pieces, message.discs) : Motion.done(pieces, message, sign)), new FrameLayout.LayoutParams(MATCH, look.dp(76), Gravity.CENTER));
        return both;
    }

    // --- panels over the screen ---

    private LinearLayout panel() {
        LinearLayout panel = column();
        panel.setBackground(look.rounded(look.panel(), Look.CORNER));
        panel.setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
        return panel;
    }

    private void leaveSettings() {
        if (settingsScreen != null) {
            settingsScreen = null;
            root.setBackgroundColor(barColor());
            messages.setTranslationZ(0);
        }
    }

    public void openOverlay(View content) {
        leaveSettings();
        overlay.removeAllViews();
        overlay.setBackgroundColor(Color.argb(look.dark ? 200 : 140, 0, 0, 0));
        overlay.setClickable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout middle = new FrameLayout(this);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER);
        params.setMargins(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
        middle.addView(content, params);
        scroll.addView(middle, new FrameLayout.LayoutParams(MATCH, MATCH));
        overlay.addView(scroll);
        brightness(false);
        simulate.setVisibility(View.GONE);
        countMessage();
    }

    public void closeOverlay() {
        leaveSettings();
        overlay.removeAllViews();
        overlay.setBackground(null);
        overlay.setClickable(false);
        codeUpdate = null;
        brightness(game.dimmed());
        simulate.setVisibility(View.VISIBLE);
        countMessage();
    }

    private void confirm(String text, String yes, Runnable action) {
        confirm(text, yes, getString(R.string.no), action);
    }

    private void confirm(String text, String yes, String no, Runnable action) {
        LinearLayout panel = panel();
        panel.addView(look.text(text, 20, look.panelText()));
        panel.addView(button(yes, () -> {
            closeOverlay();
            action.run();
        }), gap(MATCH, WRAP, 16));
        panel.addView(button(no, this::closeOverlay), gap(MATCH, WRAP, 8));
        openOverlay(panel);
    }

    /** The camera is pretended too: what it sees is chosen in the Simulate panel. */
    private void openCamera() {
        if (!settings.getBoolean("explained", false)) {
            settings.edit().putBoolean("explained", true).apply();
            LinearLayout panel = panel();
            panel.addView(look.text(getString(R.string.camera_why), 20, look.panelText()));
            panel.addView(button("OK", this::openCamera), gap(MATCH, WRAP, 16));
            openOverlay(panel);
            return;
        }
        LinearLayout panel = column();
        panel.setBackground(look.rounded(Color.BLACK, Look.CORNER));
        panel.setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
        TextView frame = look.text("[        ]", 90, Color.parseColor("#9E9E9E"));
        frame.setSingleLine();
        panel.addView(frame);
        panel.addView(look.text(getString(R.string.camera_hint), 19, Color.parseColor("#C8C8C8")), gap(MATCH, WRAP, 8));
        panel.addView(SimulatePanel.codes(this, game, this::closeOverlay), gap(MATCH, WRAP, 16));
        panel.addView(button(getString(R.string.close), this::closeOverlay), gap(MATCH, WRAP, 16));
        openOverlay(panel);
    }

    private Runnable codeUpdate;

    private void showCode(Role role, int team) {
        LinearLayout panel = column();
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setBackground(look.rounded(Color.WHITE, Look.CORNER));  // light in both themes: it has to be scanned (G13)
        panel.setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
        TextView head = look.bold(TextUtils.concat(animal(team), "  ", teamName(team)), 22, look.textOn(team));
        head.setBackground(look.rounded(look.team(team), Look.CORNER));
        head.setPadding(0, look.dp(8), 0, look.dp(8));
        panel.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));
        panel.addView(look.text(getString(role == Role.HUNTER ? R.string.show_code_hunters : role == Role.RECEIVER
                ? R.string.show_code_receiver : R.string.show_code_leader), 18, Color.BLACK), gap(MATCH, WRAP, 8));
        PretendCode code = new PretendCode(this);
        panel.addView(code, gap(look.dp(270), look.dp(270), 8));
        TextView refresh = look.text("", 14, Color.DKGRAY);
        panel.addView(refresh, gap(MATCH, WRAP, 8));
        long opened = System.currentTimeMillis();
        codeUpdate = () -> {
            long age = System.currentTimeMillis() - opened;
            code.show(team * 100 + role.ordinal() + 1000 * (age / CODE_MS));
            refresh.setText(role == Role.LEADER ? "" : getString(R.string.code_refresh, (CODE_MS - age % CODE_MS) / 1000 + 1));
        };
        if (game.role == Role.MASTER && role == Role.LEADER) {
            panel.addView(SimulatePanel.small(this, "a leader scans this", () -> {
                closeOverlay();
                SimulatePanel.leaderJoins(game, team);
            }), gap(MATCH, WRAP, 8));
        }
        TextView close = look.bold(getString(R.string.close), 19, Color.BLACK);
        close.setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(16));
        close.setBackground(look.rounded(Color.parseColor("#DDE3E7"), Look.CORNER));
        close.setOnClickListener(view -> closeOverlay());
        panel.addView(close, gap(MATCH, WRAP, 4));
        openOverlay(panel);
        Runnable mine = codeUpdate;
        mine.run();
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (codeUpdate == mine) {
                    mine.run();
                    handler.postDelayed(this, 500);
                }
            }
        }, 500);
    }

    // --- settings: outside the game, and in the style of the phone (G68) ---

    private void showSettings() {
        if (game.busy) {
            return;
        }
        SettingsScreen screen = new SettingsScreen(this, look.dark, getString(R.string.menu), getString(R.string.close), this::closeOverlay);
        screen.section(getString(R.string.general));
        String language = settings.getString("language", "");
        screen.pullDown(getString(R.string.language), new String[]{getString(R.string.like_phone), "Nederlands", "English"},
                language.isEmpty() ? 0 : language.equals("nl") ? 1 : 2, which -> {
                    settings.edit().putString("language", new String[]{"", "nl", "en"}[which]).commit();
                    recreate();
                });
        screen.pullDown(getString(R.string.theme), new String[]{getString(R.string.like_phone), getString(R.string.light),
                getString(R.string.dark)}, settings.getInt("theme", 0), this::setNight);
        screen.checkBox(getString(R.string.sound), getString(R.string.sound_hint), settings.getBoolean("sound", false),
                on -> settings.edit().putBoolean("sound", on).apply());

        screen.section(getString(R.string.help));
        screen.item(getString(R.string.help_with, title(game.screen())), "", this::showHelp);
        if (!game.gameLink().isEmpty()) {
            screen.outside(getString(R.string.online_help), getString(R.string.needs_internet), this::openOnlineHelp);
        }
        screen.item(getString(R.string.about), "", () -> info(getString(R.string.about), getString(R.string.about_text)));

        screen.section(getString(R.string.the_game));
        if (game.role == Role.NONE) {
            screen.item(getString(R.string.create_game), "", this::createGame);
        } else {
            if (game.role != Role.MASTER) {
                screen.item(getString(R.string.scan_code), getString(R.string.scan_code_why), this::openCamera);  // G70
            }
            screen.item(getString(R.string.leave), "", () -> ask(getString(R.string.leave), getString(R.string.confirm_leave)
                    + leaveWarning(game.role != Role.MASTER), getString(R.string.leave), game::leave));
        }

        overlay.removeAllViews();
        overlay.setClickable(true);
        overlay.addView(screen.view, new FrameLayout.LayoutParams(MATCH, MATCH));
        root.setBackgroundColor(screen.background);
        messages.setTranslationZ(look.dp(1));  // what happens in the game stays visible
        countMessage();
        simulate.setVisibility(View.GONE);
        settingsScreen = screen;
    }

    private void setNight(int which) {
        settings.edit().putInt("theme", which).commit();
        if (Build.VERSION.SDK_INT >= 31) {  // so that starting the app is dark too (G13)
            getSystemService(UiModeManager.class).setApplicationNightMode(which == 1 ? UiModeManager.MODE_NIGHT_NO
                    : which == 2 ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_AUTO);
        }
        recreate();
    }

    private void info(String title, String text) {
        show(dialog(title, text).setPositiveButton(getString(R.string.close), null));
    }

    private void ask(String title, String text, String yes, Runnable action) {
        show(dialog(title, text).setNegativeButton(getString(R.string.no), null).setPositiveButton(yes, (dialog, which) -> {
            closeOverlay();
            action.run();
        }));
    }

    private AlertDialog.Builder dialog(String title, String text) {
        return new AlertDialog.Builder(settingsScreen.context).setTitle(title).setMessage(text);
    }

    private void show(AlertDialog.Builder builder) {
        dialog = builder.show();
    }

    private void showHelp() {
        info(getString(R.string.help_with, title(game.screen())), getString(getResources().getIdentifier(
                "help_" + game.screen().name().toLowerCase(Locale.ROOT), "string", getPackageName())));
    }

    /** In the phone's browser, so this app needs no internet itself (G64). */
    private void openOnlineHelp() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(game.gameLink())));
        } catch (android.content.ActivityNotFoundException e) {
            info(getString(R.string.online_help), game.gameLink());  // no browser: then at least show the address
        }
    }

    private void createGame() {
        String title = getString(R.string.create_game);
        if (game.gameNearby) {
            ask(title, getString(R.string.create_locked), getString(R.string.create_anyway), game::createGame);
        } else {
            ask(title, getString(R.string.confirm_create), getString(R.string.yes), game::createGame);
        }
    }
}
