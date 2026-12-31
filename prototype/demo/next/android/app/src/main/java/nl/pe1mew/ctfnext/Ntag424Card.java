package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/** The normal game card: the token is behind key 3, and the public status is separate. */
public final class Ntag424Card implements GameCard {
    private static final int ONBOARDED = 0x42, REFUSED_KEY = 0x91AE;
    private static final int STATUS_FILE = 2, STATUS_OFFSET = 253, STATUS_FORMAT = 1, EMPTY = 1;
    private static final int TOKEN_FILE = 3, FILE_SIZE = 128;
    private final Ntag424 card;
    private byte[] status = new byte[3];

    public Ntag424Card(Ntag424.Link link) {
        card = new Ntag424(link);
    }

    private int replacedKeys() throws IOException, Ntag424.CardException {
        int replaced = 0;
        for (int key = 0; key < 5; key++) {
            replaced += card.keyVersion(key) == ONBOARDED ? 1 : 0;
        }
        return replaced;
    }

    @Override
    public boolean isGameCard() throws IOException, Ntag424.CardException {
        try {
            card.select();
            if (replacedKeys() != 5) {
                return false;
            }
        } catch (Ntag424.CardException e) {
            return false;  // another kind of card: it doesn't know these commands
        }
        status = card.readPublic(STATUS_FILE, STATUS_OFFSET, 3);
        return true;
    }

    @Override
    public boolean restored(byte[] token) throws IOException, Ntag424.CardException {
        card.select();
        return replacedKeys() == 0;
    }

    @Override
    public byte[] open(byte[] tokenFileKey, byte[] uid)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Taker.Refused {
        try {
            card.login(3, Ntag424.cmac(tokenFileKey, Ntag424.join(new byte[]{1}, uid, new byte[]{3})));
        } catch (Ntag424.CardException e) {
            if (e.status == REFUSED_KEY) {  // never repeat this: the card counts it (C10)
                throw new Taker.Refused(Taker.Reason.OTHER_GAME);
            }
            throw e;
        }
        return card.read(TOKEN_FILE, FILE_SIZE);
    }

    @Override
    public void empty() throws IOException, GeneralSecurityException, Ntag424.CardException {
        card.write(TOKEN_FILE, new byte[FILE_SIZE]);
        if (!Arrays.equals(card.read(TOKEN_FILE, FILE_SIZE), new byte[FILE_SIZE])) {
            throw new IOException("the card is not empty yet");
        }
    }

    @Override
    public void showEmpty() {
        if (status.length != 3 || status[0] != STATUS_FORMAT || status[2] == EMPTY) {
            return;
        }
        try {
            card.write(STATUS_FILE, STATUS_OFFSET + 2, new byte[]{EMPTY});
        } catch (IOException | Ntag424.CardException | GeneralSecurityException | RuntimeException e) {
            // The token is what counts. The next game app that reads this card corrects the status.
        }
    }
}
