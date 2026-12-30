package nl.pe1mew.ctfgui.engine;

import java.util.Locale;

/** The web address on a card for whoever finds it (G62). The same rules as found.py of the demo. */
public final class Link {
    public enum Problem { NONE, NOT_HTTPS, NOT_WEB, TOO_LONG }

    /** Characters after https:// or https://www. that fit on every kind of card. */
    public static final int ROOM = 36;

    private Link() {
    }

    /** The address as it goes on the card; empty means none. */
    public static String tidy(String text) {
        String url = text.trim();
        return url.isEmpty() || url.contains("://") ? url : "https://" + url;
    }

    /** How many characters still fit; negative if it is too long. */
    public static int left(String text) {
        String url = tidy(text), low = url.toLowerCase(Locale.ROOT);
        int prefix = low.startsWith("https://www.") ? 12 : low.startsWith("https://") ? 8 : 0;
        return ROOM - (url.length() - prefix);
    }

    public static Problem check(String text) {
        String url = tidy(text);
        if (url.isEmpty()) {
            return Problem.NONE;
        }
        if (!url.toLowerCase(Locale.ROOT).startsWith("https://")) {
            return Problem.NOT_HTTPS;
        }
        String host = url.substring(8).split("/", 2)[0];
        if (!host.matches("[^.]+(\\.[^.]+)+") || !url.matches("[!-~]+")) {
            return Problem.NOT_WEB;
        }
        return left(url) < 0 ? Problem.TOO_LONG : Problem.NONE;
    }
}
