package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.security.GeneralSecurityException;

/** What the game needs from a card, so that every kind of card follows the same steps in Taker and TeamCards. */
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

    // --- for a leader, see TeamCards

    /** From the public status: 0 is no team yet, and -1 a status that this app doesn't know. After isGameCard(). */
    int team();

    /** What anyone who finds the card can read, if this kind of card can lose its mark. Otherwise nothing. After isGameCard(). */
    byte[] message() throws IOException;

    /** F7: there are zeros where the mark of the game must be, as when a leader's phone lost the card. After isGameCard(). */
    boolean lostItsMark();

    /** Put this token on the card, and read it back. After open(). */
    void write(byte[] token) throws IOException, GeneralSecurityException, Ntag424.CardException;

    /** Make the public status right, and read it back. After open() or write(), and the last thing to do. */
    void show(int team, boolean carries) throws IOException, GeneralSecurityException, Ntag424.CardException;
}
