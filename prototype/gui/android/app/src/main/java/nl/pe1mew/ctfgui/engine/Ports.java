package nl.pe1mew.ctfgui.engine;

/**
 * Everything from outside the app. In the behavioural app these are pretended (package sim); later the real
 * functions of the demo take their place, without changing the engine or the screens.
 */
public final class Ports {
    private Ports() {
    }

    public enum What { TOKEN, EMPTY, NOT_GAME, MOVED }

    /** DONE; MOVED: nothing happened; HALF: the same card must come back; INVALID: refused. */
    public enum Outcome { DONE, MOVED, HALF, INVALID }

    /** A card that is held against the phone now. */
    public interface Card {
        What look();

        /** Team number, 1 to 7. Only for game cards. */
        int team();

        Outcome take();

        Outcome load();

        Outcome prepare();

        Outcome restore();
    }

    public enum CodeState { OK, OLD, WRONG }

    /** What was in a scanned code. */
    public static final class Code {
        public final CodeState state;
        public final Game.Role role;
        public final int team;

        public Code(CodeState state, Game.Role role, int team) {
            this.state = state;
            this.role = role;
            this.team = team;
        }
    }

    public interface Answer {
        void done();

        void none();
    }

    /** Another phone that is close by. */
    public interface Contact {
        void handIn(int tokens, Answer answer);

        void joinAsLeader(Answer answer);

        void stop();

        /** For the external scoreboard. */
        void sendScore(int team, int tokens);
    }

    public interface Clock {
        long now();
    }

    public interface Store {
        String load();

        void save(String text);
    }
}
