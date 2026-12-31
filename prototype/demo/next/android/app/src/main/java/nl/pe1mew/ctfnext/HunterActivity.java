package nl.pe1mew.ctfnext;

import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.LinearLayout;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;

/** Tries the hunter's part of the next version on a phone: scan the leader's code, take tokens, and keep them. No handing in yet. */
public class HunterActivity extends CardActivity {
    private static final String READY = "Hold a card against the back of the phone.";
    private static final String LEFT = "left-";

    // Once for the whole app, as in CardActivity.
    /** Cards that refused our key. Trying again would count as another failed login on the card (C10). */
    private static final Set<String> otherGame = new HashSet<>();

    private static volatile Player player;

    private File file;

    @Override
    void addButtons() {
        LinearLayout row = row();
        button(row, "Scan code", this::scanCode);
        button(row, "Leave game", this::askToLeave);
    }

    @Override
    String idle() {
        return player == null ? "Scan the code on your leader's phone." : READY;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        file = new File(getFilesDir(), "player.txt");
        show(GREY, "Scan the code on your leader's phone.");
        forgetOld();
        if (player != null) {
            show(GREY, READY);
        } else if (file.exists()) {
            try {
                player = Player.open(file);
                show(GREY, READY);
            } catch (GameFile.StorageException e) {
                Log.e(TAG, "saved game", e);
                show(RED, "The saved game can't be read. It is left as it is.");
            }
        }
        showGame();
    }

    private void showGame() {
        Player now = player;
        String text = "Not in a game";
        if (now != null) {
            Codes.Code code = now.code();
            DateFormat time = DateFormat.getTimeInstance(DateFormat.SHORT);
            int half = now.halfTaken().size();
            text = (code.kind == Codes.HUNTER ? "Hunter" : "Receiver") + " of team " + TEAMS[code.team] + ", game " + code.gameId()
                    + "\n" + time.format(new Date(code.start * 1000)) + " to " + time.format(new Date(code.end * 1000))
                    + "\nTokens: " + now.count() + (half == 0 ? "" : "\nHalf taken: " + half + ". Tap the same card again!");
        }
        String shown = text;
        runOnUiThread(() -> game.setText(shown));
    }

    // --- the code of the leader

    @Override
    void scanned(Codes.Code code) {
        if (code.kind == Codes.LEADER) {
            show(ORANGE, "This is a code for a leader. Open CTF leader for that.");
            return;
        }
        stopCamera();
        if (file.exists() && player == null) {
            show(RED, "The saved game can't be read. Leave it first.");
        } else {
            use(code, false);
        }
    }

    private void use(Codes.Code code, boolean confirmed) {
        if (!Codes.isFresh(code, now())) {  // a question was open for a long time
            show(ORANGE, "This code is too old now. Scan it again.");
            return;
        }
        try {
            String text;
            synchronized (busy) {
                if (player == null) {
                    player = Player.join(file, code);
                    text = "You have joined.";
                } else {
                    text = player.scan(code, confirmed) == Codes.Meaning.SAME ? "The code is refreshed." : "You have another leader now. "
                            + "Your tokens are kept.";
                }
                otherGame.clear();
            }
            Log.i(TAG, "code accepted");
            show(GREEN, text + "\n\n" + READY);
        } catch (Player.NotAllowed e) {
            if (e.meaning == Codes.Meaning.OLD_LEADER) {
                ask("This leader seems to be replaced. Go on with this leader?", () -> use(code, true));
            } else {
                ask("This is another game, team or role. " + leaving(), () -> {
                    if (leave()) {
                        use(code, false);
                    }
                });
            }
        } catch (GameFile.StorageException e) {
            Log.e(TAG, "saving", e);
            show(RED, "The phone could not save the game. Scan the code again.");
            reopen();
        }
        showGame();
    }

    private void askToLeave() {
        if (file.exists()) {
            ask(leaving(), this::leave);
        }
    }

    private String leaving() {
        Player mine = player;
        if (mine == null) {
            return "Leave the saved game, which can't be read?";
        }
        int half = mine.halfTaken().size();
        return "Leave your game with " + mine.count() + " tokens? You can't hand them in after that."
                + (half == 0 ? "" : "\n\n" + half + " of the cards you tapped must still be tapped again. "
                        + "Those tokens will be lost to you.");
    }

    /** If the very last step of saving failed, the game is there after all. */
    private void reopen() {
        if (player == null && file.exists()) {
            try {
                player = Player.open(file);
            } catch (GameFile.StorageException e) {
                Log.e(TAG, "saved game", e);
            }
        }
    }

    /** T8: tokens of a game that was left are kept until a day after its end. */
    private void forgetOld() {
        String[] names = getFilesDir().list((folder, name) -> name.matches(LEFT + "\\d+-\\d+\\.txt"));
        for (String name : names == null ? new String[0] : names) {
            if (now() > Long.parseLong(name.split("-")[1]) + 24 * 3600 && !new File(getFilesDir(), name).delete()) {
                Log.e(TAG, "an old game could not be removed");
            }
        }
    }

    private boolean leave() {
        synchronized (busy) {
            try {
                if (player != null) {
                    player.leave(new File(getFilesDir(), LEFT + player.code().end + "-" + System.currentTimeMillis() + ".txt"));
                } else {  // when that game ended is not known
                    Player.leaveDamaged(file, new File(getFilesDir(), LEFT + now() + "-" + System.currentTimeMillis() + ".txt"));
                }
            } catch (GameFile.StorageException e) {
                Log.e(TAG, "leaving", e);
                show(RED, "The phone could not leave the game.");
                return false;
            }
            player = null;
            otherGame.clear();
        }
        show(GREY, "Scan the code on your leader's phone.");
        showGame();
        return true;
    }

    // --- cards

    @Override
    boolean tapped(Connection found, byte[] cardUid) {
        String uid = Ntag424.hex(cardUid);
        synchronized (busy) {
            Player mine = player;
            if (mine == null) {
                show(GREY, "Scan the code on your leader's phone first.");
                return true;
            }
            if (otherGame.contains(uid)) {
                refused(Taker.Reason.OTHER_GAME);
                return true;
            }
            long start = SystemClock.elapsedRealtime();
            try {
                found.radio.connect();
                Taker.Taken taken = new Taker(mine).take(found.card, cardUid, now());
                long ms = SystemClock.elapsedRealtime() - start;
                buzz(DONE);
                Log.i(TAG, "taken in " + ms + " ms" + (taken.again ? ", and there is another" : ""));
                show(GREEN, (mine.code().kind == Codes.HUNTER ? "Token captured from " : "Token delivered for ")
                        + TEAMS[taken.token.team] + "\n\n" + ms + " ms"
                        + (taken.again ? "\n\nThere is another token on this card. Take it away, and tap it again." : ""));
            } catch (Taker.Refused e) {
                Log.i(TAG, "refused: " + e.reason);
                if (e.reason == Taker.Reason.OTHER_GAME) {
                    otherGame.add(uid);
                }
                refused(e.reason);
            } catch (IOException | SecurityException | Ntag424.CardException e) {
                // Android throws a SecurityException when the card was swapped or tapped again.
                boolean half = mine.halfTaken().contains(uid);
                Log.i(TAG, "connection lost after " + (SystemClock.elapsedRealtime() - start) + " ms, half taken: " + half + ", " + e);
                buzz(half ? HALF : REFUSED);
                show(half ? RED : ORANGE, half ? "Tap this card again!\n\nThe token is only half taken. Hold the SAME card against the "
                        + "phone until it vibrates." : "Card moved too early.\n\nHold it still until the phone vibrates.");
                return false;
            } catch (GameFile.StorageException e) {
                Log.e(TAG, "saving", e);
                buzz(HALF);
                show(RED, "The phone could not save the token. Tap the same card again.");
                return false;
            } catch (Exception e) {
                Log.e(TAG, "taking", e);
                buzz(REFUSED);
                show(RED, "Something went wrong in the app. Tell your leader.");
            } finally {
                showGame();
            }
        }
        return true;
    }

    private void refused(Taker.Reason reason) {
        buzz(REFUSED);
        switch (reason) {
            case EMPTY: show(GREY, "This card is empty."); break;
            case NOT_STARTED: show(ORANGE, "The game hasn't started yet."); break;
            case OVER: show(ORANGE, "The game is over."); break;
            case NOT_GAME: show(RED, "This is not a card of the game."); break;
            case OTHER_GAME: show(RED, "This card belongs to another game."); break;
            case OWN_TEAM: show(RED, "This card is from your own team."); break;
            case OTHER_TEAM: show(RED, "This card is not from your team."); break;
            case TAKEN_BEFORE: show(RED, "You took this token before."); break;
            case IS_COPY: show(RED, "This token was copied from another card. Take the card to the Game Master."); break;
            case NOT_VALID: show(RED, "The token on this card is not valid."); break;
            default: show(RED, "There is something unknown on this card.");
        }
    }
}
