package nl.pe1mew.ctfgui.sim;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import nl.pe1mew.ctfgui.engine.Ports;

/** The pretended outside world: time, other phones, cards and storage. Nothing here is real, except the storage. */
public final class World implements Ports.Clock, Ports.Contact, Ports.Store {
    /** Whether a phone close by answers. */
    public boolean answers = true;
    public String lastScore = "-";
    private long shift;
    private final SharedPreferences saved;
    private final Handler handler = new Handler(Looper.getMainLooper());

    public World(SharedPreferences saved) {
        this.saved = saved;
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

    private void answer(Ports.Answer answer) {
        handler.postDelayed(answers ? answer::done : answer::none, answers ? 1800 : 5000);
    }

    @Override
    public void handIn(int tokens, Ports.Answer answer) {
        answer(answer);
    }

    @Override
    public void joinAsLeader(Ports.Answer answer) {
        answer(answer);
    }

    @Override
    public void stop() {
        handler.removeCallbacksAndMessages(null);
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
