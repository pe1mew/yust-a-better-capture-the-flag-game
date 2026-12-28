package nl.pe1mew.ctfdemo;

import java.io.IOException;

/** The public status on a card: readable by any phone, without joining. Information, not proof. */
public final class CardStatus {
    public static final int EMPTY = 1, CARRIES = 2;
    private static final int FILE = 2, OFFSET = 253, FORMAT = 1;

    /** False for cards that were not prepared for the game. */
    public final boolean gameCard;
    /** 0 if the card has no status that this app understands. */
    public final int team, value;

    private CardStatus(boolean gameCard, int team, int value) {
        this.gameCard = gameCard;
        this.team = team;
        this.value = value;
    }

    static CardStatus notAGameCard() {
        return new CardStatus(false, 0, 0);
    }

    static CardStatus of(int team, int value) {
        return new CardStatus(true, team, value);
    }

    public static CardStatus read(Ntag424 card) throws IOException {
        try {
            card.select();
            if (card.keyVersion(3) != Capture.ONBOARDED) {
                return new CardStatus(false, 0, 0);
            }
            byte[] raw = card.readPublic(FILE, OFFSET, 3);
            boolean known = raw.length == 3 && raw[0] == FORMAT && raw[1] != 0;
            return new CardStatus(true, known ? raw[1] & 0xFF : 0, known ? raw[2] & 0xFF : 0);
        } catch (Ntag424.CardException e) {
            return new CardStatus(false, 0, 0);
        }
    }

    /** Call after taking a token or finding none, logged in with key 3. Does nothing if it is right. */
    void markEmpty(Ntag424 card) {
        if (team == 0 || value == EMPTY) {
            return;
        }
        try {
            card.write(FILE, OFFSET + 2, new byte[]{EMPTY});
        } catch (IOException | Ntag424.CardException | java.security.GeneralSecurityException e) {
            // The token is what counts. The next game app that reads this card corrects the status.
        }
    }

    public String describe() {
        if (!gameCard) {
            return "Not a game card";
        }
        String status = value == EMPTY ? "empty" : value == CARRIES ? "carries a token" : null;
        return team == 0 || status == null ? "Game card, unknown status"
                : "Team " + (team <= 26 ? String.valueOf((char) ('A' + team - 1)) : String.valueOf(team))
                        + ", " + status;
    }
}
