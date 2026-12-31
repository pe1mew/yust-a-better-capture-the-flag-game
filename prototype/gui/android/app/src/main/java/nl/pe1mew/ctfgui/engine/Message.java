package nl.pe1mew.ctfgui.engine;

/** A message for the user. The screen turns the key into text. */
public final class Message {
    public enum Kind { SUCCESS, WARNING, ERROR }

    public enum Key {
        CAPTURED, DELIVERED, LOADED, HANDED_IN, JOINED_LEADER, JOINED_RECEIVER, JOINED_HUNTER, RECEIVED,
        CARD_PREPARED, CARD_RESTORED, CARD_ADDED, TEAM_JOINED, TEAM_HANDED_IN,
        CARD_EMPTY, MOVED, HALF, ALREADY_LOADED, OTHER_TEAM, OWN_TEAM, INVALID_TOKEN, NOT_GAME_CARD,
        COPIED, COPY_CLEARED, COPY_RESTORE_FIRST, OTHER_GAME,
        CODE_OLD, CODE_WRONG, NOT_STARTED, NO_ANSWER, BLUETOOTH_OFF, NFC_OFF, NONE_LEFT,
        TEN_MINUTES, ONE_MINUTE, STARTED, OVER, ONE_KIND, NOT_COMPLETE,
        NEW_LEADER, SAME_LEADER, REFUSED, NO_ANSWER_AGAIN, REFUSED_MASTER, CODE_USED, REPLACED, LEADER_REPLACED, KIND_TOLD,
        TEAM_KIND, TEAM_CLOSED, CARDS_LOST
    }

    public final Kind kind;
    public final Key key;
    /** Team that the message is about, or 0. */
    public final int team;
    /** Number in the text, or 0. */
    public final int number;

    Message(Kind kind, Key key, int team, int number) {
        this.kind = kind;
        this.key = key;
        this.team = team;
        this.number = number;
    }
}
