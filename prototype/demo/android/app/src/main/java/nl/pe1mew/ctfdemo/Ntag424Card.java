package nl.pe1mew.ctfdemo;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/** The normal game card: the token is behind a key, and the public status is separate. */
public final class Ntag424Card implements GameCard {
    private static final int FILE_NO = 3, FILE_SIZE = 128;
    private final Ntag424 card;

    public Ntag424Card(Ntag424.Link link) {
        card = new Ntag424(link);
    }

    @Override
    public CardStatus status() throws IOException {
        return CardStatus.read(card);
    }

    @Override
    public String open(byte[] tokenFileKey, byte[] uid)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Capture.Refused {
        try {
            card.login(3, Ntag424.cmac(tokenFileKey, Ntag424.join(new byte[]{1}, uid, new byte[]{3})));
        } catch (Ntag424.CardException e) {
            if (e.status == 0x91AE) {
                throw new Capture.Refused("This card belongs to another game");
            }
            throw e;
        }
        return "Card is genuine";
    }

    @Override
    public byte[] contents() throws IOException, GeneralSecurityException, Ntag424.CardException {
        return card.read(FILE_NO, FILE_SIZE);
    }

    @Override
    public void empty() throws IOException, GeneralSecurityException, Ntag424.CardException {
        card.write(FILE_NO, new byte[FILE_SIZE]);
        if (!Arrays.equals(card.read(FILE_NO, FILE_SIZE), new byte[FILE_SIZE])) {
            throw new IOException("the card is not empty yet");
        }
    }

    @Override
    public void markEmpty(CardStatus shown) {
        shown.markEmpty(card);
    }
}
