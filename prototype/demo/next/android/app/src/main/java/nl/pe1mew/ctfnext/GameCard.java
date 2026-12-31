package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.security.GeneralSecurityException;

/** What taking a token needs from a card, so that every kind of card follows the same steps in Taker. */
interface GameCard {
    /** Prepared for this version of the game. Needs no key. Call it first. */
    boolean isGameCard() throws IOException, Ntag424.CardException;

    /** It is certainly no game card any more, and this token is not on it. */
    boolean restored(byte[] token) throws IOException, Ntag424.CardException;

    /** The token file: a length byte, then what is on the card. Only the first byte counts if it is 0. */
    byte[] open(byte[] tokenFileKey, byte[] uid)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Taker.Refused;

    /** Remove the token and check that it is gone. After open(). */
    void empty() throws IOException, GeneralSecurityException, Ntag424.CardException;

    /** Correct the public status if it isn't "empty" and this kind of card has one apart. After open(). Never fails (C9). */
    void showEmpty();
}
