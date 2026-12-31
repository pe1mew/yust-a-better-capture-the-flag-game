package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/**
 * The leader of a hunted team adds cards to the team, and loads tokens onto them. Same steps as TeamCards in cards.py.
 *
 * An IOException or CardException means: tap the same card again, and that finishes the job. now: in seconds.
 */
public final class TeamCards {
    /** Seconds in which a leader can finish adding a tag that was pulled away (F7). */
    private static final int ADD_AGAIN = 120;

    private final Leader leader;

    public TeamCards(Leader leader) {
        this.leader = leader;
    }

    /**
     * C14, F7. Returns false if the card had been counted before. confirmed: also a card of another team (OTHER_TEAM is a
     * question).
     */
    public boolean add(GameCard card, byte[] cardUid, long now, boolean confirmed)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Taker.Refused {
        notOver(now);
        String uid = Ntag424.hex(cardUid);
        boolean isGame = card.isGameCard();
        byte[] message = card.message();
        Leader.Adding before = leader.adding(uid);
        // After those two minutes it can have been restored, and a blank tag has zeros on page 15 too.
        boolean brokenOff = before != null && now >= before.at && now - before.at <= ADD_AGAIN && card.lostItsMark()
                && Arrays.equals(message, before.message);
        int team = brokenOff ? before.team : team(card, isGame);
        byte[] record = record(card, cardUid);
        if (record.length == Token.SIZE) {
            throw refusal(record, cardUid);
        }
        int own = leader.joined.team;
        if (team != own || brokenOff) {
            if (team != 0 && !brokenOff && !confirmed) {
                throw new Taker.Refused(Taker.Reason.OTHER_TEAM);
            }
            leader.setAdding(uid, new Leader.Adding(team, now, message));  // before the card changes
        }
        card.show(own, false);
        return leader.added(uid);
    }

    /**
     * C6, C8, C15 and G51: makes one token and writes it. early: also before the start (NOT_STARTED is a question).
     *
     * T6: after an error, a token that did reach the card is finished. If the card is empty it gets a new one: the first may have
     * been on it and taken since, and would be worth nothing the second time.
     */
    public void load(GameCard card, byte[] cardUid, long now, boolean early)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Taker.Refused {
        notOver(now);
        if (now < leader.joined.start && !early) {
            throw new Taker.Refused(Taker.Reason.NOT_STARTED);
        }
        String uid = Ntag424.hex(cardUid);
        int team = team(card, card.isGameCard());
        if (team != leader.joined.team) {
            throw new Taker.Refused(team == 0 ? Taker.Reason.NO_TEAM : Taker.Reason.OTHER_TEAM);
        }
        byte[] record = record(card, cardUid), token = leader.loading(uid);
        if (token == null || !Arrays.equals(record, token)) {
            if (record.length == Token.SIZE) {
                throw refusal(record, cardUid);
            }
            if (record.length != 0) {  // R2: before the token replaces it
                leader.keepReceipt(record, now);
            }
            card.write(leader.newToken(cardUid, now));
        }
        card.show(team, true);
        leader.loaded(uid);
    }

    private void notOver(long now) throws Taker.Refused {
        if (now >= leader.joined.end) {
            throw new Taker.Refused(Taker.Reason.OVER);
        }
    }

    private static int team(GameCard card, boolean isGame) throws Taker.Refused {
        if (!isGame) {
            throw new Taker.Refused(Taker.Reason.NOT_GAME);
        }
        if (card.team() < 0) {
            throw new Taker.Refused(Taker.Reason.UNKNOWN);
        }
        return card.team();
    }

    /** Nothing, a token or a receipt. */
    private byte[] record(GameCard card, byte[] uid)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Taker.Refused {
        byte[] contents = card.open(leader.joined.fileKey, uid);
        int length = contents[0] & 0xFF;
        if (length != 0 && length != Token.SIZE && length != Token.RECEIPT_SIZE) {
            throw new Taker.Refused(Taker.Reason.UNKNOWN);
        }
        return Arrays.copyOfRange(contents, 1, 1 + length);
    }

    /** Why a card with this token is left alone. */
    private Taker.Refused refusal(byte[] record, byte[] uid) throws GeneralSecurityException {
        Token token = Token.read(record, leader.joined.teamKeys);
        return new Taker.Refused(token == null ? Taker.Reason.NOT_VALID
                : Arrays.equals(token.uid, uid) ? Taker.Reason.HAS_TOKEN : Taker.Reason.IS_COPY);
    }
}
