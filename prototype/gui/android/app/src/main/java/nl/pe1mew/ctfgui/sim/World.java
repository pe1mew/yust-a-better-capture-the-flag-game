package nl.pe1mew.ctfgui.sim;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import nl.pe1mew.ctfgui.engine.Game;
import nl.pe1mew.ctfgui.engine.Ports;

/** The pretended outside world: time, other phones, cards and storage. Nothing here is real, except the storage. */
public final class World implements Ports.Clock, Ports.Contact, Ports.Store {
    /** What a phone close by does. BREAKS: after joining, or else before answering. */
    public enum Reply { YES, NO, REFUSES, BREAKS }

    public Reply reply = Reply.YES;
    public String lastScore = "-";
    private long shift;
    private final SharedPreferences saved;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Activity activity;
    private AlertDialog window;

    public World(SharedPreferences saved, Activity activity) {
        this.saved = saved;
        this.activity = activity;
        shift = saved.getLong("shift", 0);
    }

    @Override
    public long now() {
        return System.currentTimeMillis() + shift;
    }

    /** Move the clock to this time, or back to the real time with 0. */
    public void setTime(long time) {
        shift = time == 0 ? 0 : time - System.currentTimeMillis();
        saved.edit().putLong("shift", shift).apply();
    }

    /** The numbers are those of the table of team colours; 00 is the Game Master (G78). */
    private void exchange(int team, Ports.Answer answer, boolean joining) {
        answer.asks();
        if (reply == Reply.NO) {  // then Android finds nothing, and shows nothing
            handler.postDelayed(answer::none, 5000);
        } else {
            handler.postDelayed(() -> showWindow("CTF team 0" + team, answer, joining), 1800);
        }
    }

    /** Looks a little like the window in which Android asks to confirm the other phone. */
    private void showWindow(String name, Ports.Answer answer, boolean joining) {
        window = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(name).setMessage("Android (SIM)").setCancelable(false)
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> answer.cancelled())
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    answer.chosen();
                    handler.postDelayed(answer::connected, 900);
                    handler.postDelayed(reply == Reply.REFUSES ? answer::refused : reply == Reply.YES ? answer::done
                            : joining ? answer::notTold : answer::none, 2600);
                }).show();
    }

    @Override
    public void handIn(int toTeam, int tokens, Ports.Answer answer) {
        exchange(toTeam, answer, false);
    }

    @Override
    public void joinAsLeader(Game.Kind kind, Ports.Answer answer) {
        exchange(0, answer, true);
    }

    @Override
    public void tellKind(Game.Kind kind, Ports.Answer answer) {
        exchange(0, answer, false);
    }

    @Override
    public void stop() {
        handler.removeCallbacksAndMessages(null);
        if (window != null) {
            window.dismiss();
            window = null;
        }
    }

    @Override
    public void sendScore(int team, int tokens) {
        lastScore = "team " + team + ": " + tokens;
    }

    @Override
    public String load() {
        return saved.getString("game", null);
    }

    @Override
    public void save(String text) {
        saved.edit().putString("game", text).apply();
    }

    /** A card that is held against the phone. */
    public static Ports.Card card(Ports.What what, int team, Ports.Outcome outcome) {
        return new Ports.Card() {
            @Override
            public Ports.What look() {
                return what;
            }

            @Override
            public String id() {
                return "card of team " + team;  // so there is one card for each team
            }

            @Override
            public int team() {
                return team;
            }

            @Override
            public Ports.Outcome take() {
                return outcome;
            }

            @Override
            public Ports.Outcome load() {
                return outcome;
            }

            @Override
            public Ports.Outcome prepare(String link) {
                return outcome;
            }

            @Override
            public Ports.Outcome restore() {
                return outcome;
            }
        };
    }
}
