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
        TEAM_KIND, KIND_FIXED, TEAM_NOW_HUNTED, TEAM_NOW_HUNTERS, TEAM_CLOSED, CARDS_LOST
    }

    /** What the message shows moving: from a card or another phone to this phone (IN), or from it (OUT) (G86). */
    public enum Move { NONE, CARD_IN, CARD_OUT, PHONE_IN, PHONE_OUT, SAME_CARD, JOIN }

    public static final int MOST_DISCS = 5;

    public final Kind kind;
    public final Key key;
    /** Team that the message is about, or 0. */
    public final int team;
    /** Number in the text, or 0. */
    public final int number;

    public final Move move;
    /** The tokens that move: for each one the team that it came from as a digit, or 0 if this phone doesn't know. */
    public final String discs;

    /** It changed the large number on the screen, which is under the message. */
    public boolean number(Game game) {
        if (game.busy) {
            return false;
        }
        switch (key) {
            case CAPTURED:
            case DELIVERED:
            case LOADED:
                return true;
            case RECEIVED:
                return game.screen() == Game.Screen.RECEIVE;
            case HANDED_IN:  // after handing in to the Game Master, the number of received tokens stays
                return game.role == Game.Role.HUNTER || move == Move.NONE;
            default:
                return false;
        }
    }

    /** After this time the message goes away by itself. 0: it stays until it is tapped, or the card is back (G18). */
    public int seconds() {
        return key == Key.HALF ? 0 : kind == Kind.SUCCESS ? 4 : 10;
    }

    Message(Kind kind, Key key, int team, int number, Move move, String discs) {
        this.kind = kind;
        this.key = key;
        this.team = team;
        this.number = number;
        this.move = move;
        this.discs = discs;
    }
}
