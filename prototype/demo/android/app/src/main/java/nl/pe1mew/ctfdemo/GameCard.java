package nl.pe1mew.ctfdemo;

import java.io.IOException;
import java.security.GeneralSecurityException;

/** What the game needs from a card, so that every kind of card follows the same steps in Capture. */
public interface GameCard {
    /** The public status. Works without a key. */
    CardStatus status() throws IOException;

    /** Get access to the token. Returns a short text for the player. */
    String open(byte[] tokenFileKey, byte[] uid)
            throws IOException, GeneralSecurityException, Ntag424.CardException, Capture.Refused;

    /** Length byte, then the token or receipt. Only the first byte counts if it is 0. */
    byte[] contents() throws IOException, GeneralSecurityException, Ntag424.CardException;

    /** Remove the token and check that it is gone. */
    void empty() throws IOException, GeneralSecurityException, Ntag424.CardException;

    /** Correct the public status after emptying, if this kind of card has a separate one. Never fails. */
    void markEmpty(CardStatus shown);
}
