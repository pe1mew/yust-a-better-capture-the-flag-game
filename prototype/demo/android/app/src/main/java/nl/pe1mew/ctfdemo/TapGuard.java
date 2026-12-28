package nl.pe1mew.ctfdemo;

/**
 * Tells a new tap from a card that is simply still there. A phone can lose a card that is held against it for
 * a fraction of a second and then report it as new. Without this, a card that was only checked would have its
 * token taken a moment later.
 */
public final class TapGuard {
    /** How long a card must be away before it counts as a new tap. Held cards were lost for up to 0.45 s. */
    public static final long AWAY_MS = 1500;

    private String card = "";
    private long lastSeen;

    /** Call when a tap is finished, and as long as that card is still there. Not after a failed tap. */
    public synchronized void seen(String uid, long now) {
        card = uid;
        lastSeen = now;
    }

    public synchronized boolean stillThere(String uid, long now) {
        return card.equals(uid) && now - lastSeen < AWAY_MS;
    }
}
