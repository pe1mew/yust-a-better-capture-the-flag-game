package nl.pe1mew.ctfgui.engine;

/**
 * Everything from outside the app. In the behavioural app these are pretended (package sim); later the real
 * functions of the demo take their place, without changing the engine or the screens.
 */
public final class Ports {
    private Ports() {
    }

    /**
     * COPY: its token was made for another card. OTHER_GAME: locked with the keys of another game. REUSED: it was
     * prepared for this game, and used for something else since then.
     */
    public enum What { TOKEN, EMPTY, NOT_GAME, MOVED, COPY, OTHER_GAME, REUSED }

    /** DONE; MOVED: nothing happened; HALF: the same card must come back; INVALID: refused. */
    public enum Outcome { DONE, MOVED, HALF, INVALID }

    /** A card that is held against the phone now. */
    public interface Card {
        What look();

        /** Tells cards apart. */
        String id();

        /** Team number, 1 to 7. Only for game cards. */
        int team();

        Outcome take();

        Outcome load();

        Outcome prepare(String link);

        Outcome restore();
    }

    public enum CodeState { OK, OLD, WRONG }

    /** What was in a scanned code. */
    public static final class Code {
        public final CodeState state;
        public final Game.Role role;
        public final int team;
        /** The web address of the game, or an empty text (G64). */
        public final String link;
        /** Tells games apart. Without spaces or commas. */
        public final String game;
        /** The first leader of a team is 1, and each new one gets the next number. */
        public final int leader;
        /** Only for a leader: what the Game Master chose, or an earlier leader told. UNDECIDED if the leader decides (G81). */
        public final Game.Kind kind;

        public Code(CodeState state, Game.Role role, int team, String link, String game, int leader) {
            this(state, role, team, link, game, leader, Game.Kind.UNDECIDED);
        }

        public Code(CodeState state, Game.Role role, int team, String link, String game, int leader, Game.Kind kind) {
            this.state = state;
            this.role = role;
            this.team = team;
            this.link = link;
            this.game = game;
            this.leader = leader;
            this.kind = kind;
        }
    }

    public interface Answer {
        /** The phone is going to show a window of its own, in which the player confirms the other phone (G78). */
        void asks();

        /** The player confirmed it. */
        void chosen();

        /** The phones are connected, and are going to exchange something (G87). */
        void connected();

        /** The player pressed Cancel there. */
        void cancelled();

        void done();

        /** Only when joining as a leader: joined, but the connection broke before the kind of team was told (G82). */
        void notTold();

        void none();

        /** The other phone answered, but doesn't accept this one. */
        void refused();
    }

    /** Another phone that is close by. */
    public interface Contact {
        /** To the leader of a team, or with 0 to the Game Master. */
        void handIn(int toTeam, int tokens, Answer answer);

        /** Joins, and tells in the same contact whether the team is hunted or hunters (G82). */
        void joinAsLeader(Game.Kind kind, Answer answer);

        /** Tells the Game Master later that the team is hunted or hunters. */
        void tellKind(Game.Kind kind, Answer answer);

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
