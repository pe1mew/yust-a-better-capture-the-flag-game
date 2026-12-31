package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/**
 * Takes a token off a card (C7): read, check, save, empty the card, keep. A hunter takes those of all other teams, and a receiver
 * those of the own team (G54). Same steps as Taker in cards.py.
 */
public final class Taker {
    /** Nothing on the card has changed. The app has a message for each. */
    public enum Reason {
        NOT_GAME, OTHER_GAME, UNKNOWN, IS_COPY, NOT_VALID, OWN_TEAM, OTHER_TEAM, TAKEN_BEFORE, EMPTY, NOT_STARTED, OVER,
        HAS_TOKEN, NO_TEAM, LIMIT  // only for a leader, see TeamCards
    }

    public static final class Refused extends Exception {
        public final Reason reason;

        Refused(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }
    }

    public static final class Taken {
        public final Token token;
        /** The card carries another token now: tap it once more (C18). */
        public final boolean again;

        Taken(Token token, boolean again) {
            this.token = token;
            this.again = again;
        }
    }

    private final Player player;

    public Taker(Player player) {
        this.player = player;
    }

    /**
     * now: in seconds. An IOException or CardException means: tap the same card again. If a token was half taken and is no longer
     * on the card, it counts as taken by this phone (C18). That is all that this tap does.
     */
    public Taken take(GameCard card, byte[] cardUid, long now)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Refused {
        Codes.Code code = player.code();
        String uid = Ntag424.hex(cardUid);
        byte[] half = player.taking(uid);
        byte[] record;
        if (!card.isGameCard()) {
            if (half != null && card.restored(half)) {
                return finish(uid, half, false);
            }
            throw new Refused(Reason.NOT_GAME);
        }
        byte[] contents = card.open(code.fileKey, cardUid);
        int length = contents[0] & 0xFF;
        if (length != 0 && length != Token.SIZE && length != Token.RECEIPT_SIZE) {
            if (half != null) {
                return finish(uid, half, false);
            }
            throw new Refused(Reason.UNKNOWN);
        }
        record = Arrays.copyOfRange(contents, 1, 1 + length);
        boolean carries = length == Token.SIZE;

        if (half != null && !Arrays.equals(record, half)) {
            if (Token.isReceiptFor(record, half)) {  // a flag took it, and will hand it in
                player.dropTaking(uid);
            } else {
                Taken taken = finish(uid, half, carries);
                if (!carries) {
                    card.showEmpty();
                }
                return taken;
            }
        }
        if (!carries) {
            card.showEmpty();
            throw new Refused(Reason.EMPTY);
        }
        if (now < code.start) {
            throw new Refused(Reason.NOT_STARTED);
        }
        if (now >= code.end) {
            if (half != null) {  // it is still on the card, so there is nothing left to finish
                player.dropTaking(uid);
            }
            throw new Refused(Reason.OVER);
        }
        Token token = check(code, record, cardUid);
        player.setTaking(uid, record);  // before the card changes
        card.empty();
        player.keep(uid, record);
        card.showEmpty();
        return new Taken(token, false);
    }

    /** T7. */
    private Token check(Codes.Code code, byte[] record, byte[] uid) throws GeneralSecurityException, Refused {
        Token token = Token.read(record, code.teamKeys);
        if (token == null) {
            int team = record[1] & 0xFF;
            if (record[0] == Token.VERSION && !code.teamKeys.containsKey(team)) {
                if (team == code.team) {
                    throw new Refused(Reason.OWN_TEAM);
                }
                if (code.kind == Codes.RECEIVER && team >= 1 && team <= Codes.MAX_TEAMS) {
                    throw new Refused(Reason.OTHER_TEAM);
                }
            }
            throw new Refused(Reason.NOT_VALID);
        }
        if (!Arrays.equals(token.uid, uid)) {
            throw new Refused(Reason.IS_COPY);
        }
        if (player.has(record)) {
            throw new Refused(Reason.TAKEN_BEFORE);
        }
        return token;
    }

    private Taken finish(String uid, byte[] half, boolean again) throws GeneralSecurityException {
        Token token = Token.read(half, player.code().teamKeys);
        player.keep(uid, half);
        return new Taken(token, again);
    }
}
