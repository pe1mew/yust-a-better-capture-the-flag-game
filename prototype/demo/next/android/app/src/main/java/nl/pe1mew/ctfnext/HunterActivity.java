package nl.pe1mew.ctfnext;

import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.LinearLayout;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.text.DateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;

/** Tries the hunter's part of the next version on a phone: scan the leader's code, take tokens, and hand them in: a hunter
 * to the leader, and a receiver to the Game Master. */
public class HunterActivity extends CardActivity {
    private static final String READY = "Hold a card against the back of the phone.";
    private static final String LEFT = "left-";
    private static final String NEW_LEADER = "You have another leader now.\n\nGo there, and press Hand in.";

    // Once for the whole app, as in CardActivity.
    /** Cards that refused our key. Trying again would count as another failed login on the card (C10). */
    private static final Set<String> otherGame = new HashSet<>();

    private static volatile Player player;
    private static volatile boolean sending;
    private static volatile Sender sender;

    private File file;
    private Chooser chooser;

    @Override
    void addButtons() {
        button(row(), "Hand in", this::handIn);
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
        chooser = new Chooser(this, this::send, this::notChosen);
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
                    + "\nTokens: " + now.count() + "   To hand in: " + now.toHandIn().size() + (half == 0 ? "" : "\nHalf taken: " + half + ". Tap the same card again!");
        }
        String shown = text;
        runOnUiThread(() -> {
            game.setText(shown);
            showTeam(now == null ? 0 : now.code().team, now == null || now.code().kind == Codes.HUNTER ? "HUNTER" : "RECEIVER");
        });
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
                    boolean same = player.scan(code, confirmed) == Codes.Meaning.SAME;
                    text = same ? "The code is refreshed." : "You have another leader now. Your tokens are kept.";
                    Sender old = sender;
                    if (!same && sending && old != null) {
                        old.stop();  // it still tries to reach the old leader
                    }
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
        if (sending) {
            show(ORANGE, "Still handing in. Wait until that is done.");
        } else if (file.exists()) {
            ask(leaving(), this::leave);
        }
    }

    private String leaving() {
        Player mine = player;
        if (mine == null) {
            return "Leave the saved game, which can't be read?";
        }
        int half = mine.halfTaken().size(), waiting = mine.toHandIn().size();
        return "Leave your game?" + (waiting == 0 ? "" : " " + waiting + " of your tokens are not handed in yet, and you can't do that later.")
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
        if (sending) {  // the question can have been open for a while
            show(ORANGE, "Still handing in. Wait until that is done.");
            return false;
        }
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

    // --- handing in

    private void handIn() {
        Player mine = player;
        if (sending) {
            ask("Stop handing in? Tokens that were not confirmed stay on this phone.", () -> {
                Sender busy = sender;
                if (busy != null && sending) {
                    busy.stop();
                }
            });
            return;
        }
        if (chooser.looking()) {
            return;
        }
        stopCamera();
        if (mine == null) {
            show(GREY, "Scan the code on your leader's phone first.");
        } else if (mine.toHandIn().isEmpty() && toLeader(mine)) {  // a receiver also tells that there is nothing: the Game Master waits for it (H6)
            show(GREY, "You have nothing to hand in.");
        } else if (!bluetoothIsOn()) {
            show(ORANGE, "Bluetooth is off. Turn it on, and try again.");
        } else if (bluetoothAllowed(true, "android.permission.BLUETOOTH_CONNECT")) {
            show(GREY, "Go to " + (toLeader(mine) ? "your leader" : "the Game Master") + ".\n\nYour phone asks if it may connect. Press OK.");  // G79
            if (toLeader(mine)) {
                chooser.ask(mine.code().gameId(), mine.code().team, Announcement.LEADER_RECEIVES);
            } else {
                chooser.ask(mine.code().gameId(), 0, Announcement.MASTER_RECEIVES);
            }
        }
    }

    /** Hunters hand in to their leader, and receivers to the Game Master. */
    private static boolean toLeader(Player mine) {
        return mine.code().kind == Codes.HUNTER;
    }

    @Override
    void bluetoothAnswered(boolean allowed) {
        if (allowed) {
            handIn();
        } else {
            show(ORANGE, "Without this permission, the app can't hand in. You can allow it in the settings of the phone.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == Chooser.REQUEST) {
            chooser.answered(result, data);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        chooser.resumed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        chooser.stop();
    }

    private void notChosen(Chooser.Failure why) {
        Log.i(TAG, "nobody chosen: " + why);
        switch (why) {
            case CANCELLED: show(GREY, "Nothing was handed in."); break;
            case NOT_FOUND: show(ORANGE, (player == null || toLeader(player) ? "Your leader's phone is not found. It must have the app CTF leader open."
                    : "The Game Master is not found. Ask to choose Receive tokens there.") + " Go closer and try again."
                    + "\n\nIf that doesn't help, switch on location: some phones need that for Bluetooth."); break;
            default: show(RED, "This phone can't choose another phone.");
        }
    }

    private void send(BluetoothDevice receiver) {
        Player mine = player;
        if (mine == null || sending) {
            return;
        }
        sending = true;
        show(GREY, "Handing in ...\n\nStay close to " + (toLeader(mine) ? "your leader." : "the Game Master."));
        Sender now = sender = new Sender(() -> new BluetoothRadio(getApplicationContext(), receiver), CLOCK);
        byte[] key = mine.code().handInKey;
        now.cantRead = () -> {
            buzz(REFUSED);
            show(ORANGE, (toLeader(mine) ? "Your leader's phone" : "The Game Master") + " can't read this.\n\n" + (toLeader(mine)
                    ? "Do you have a new leader? Press Scan code, and scan your leader's code." : "Is it for another game?") + "\n\nStill trying ...");
        };
        new Thread(() -> {
            try {
                long start = SystemClock.elapsedRealtime();
                HandIn handIn = mine.handIn(new KeystoreIdentity());
                Sender.Result result = now.send(handIn);
                Log.i(TAG, "handing in took " + (SystemClock.elapsedRealtime() - start) + " ms: " + result.total() + " tokens, finished "
                        + result.finished + ", refusal " + result.refusal, result.problem);
                if (!result.finished && !Arrays.equals(key, mine.code().handInKey)) {
                    show(ORANGE, NEW_LEADER);
                } else {
                    sent(result, mine);
                }
            } catch (GameFile.StorageException e) {
                Log.e(TAG, "saving", e);
                buzz(REFUSED);
                show(RED, "The phone could not save. Your tokens are still here. Try again.");
            } catch (InterruptedException e) {
                boolean moved = !Arrays.equals(key, mine.code().handInKey);
                show(moved ? ORANGE : GREY, moved ? NEW_LEADER : "Stopped.\n\n" + mine.toHandIn().size() + " to hand in are still on this phone.");
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                Log.e(TAG, "handing in", e);
                buzz(REFUSED);
                show(RED, "Something went wrong in the app. Your tokens are still here. Try again.");
            } finally {
                sending = false;
                chooser.forget();
                showGame();
            }
        }).start();
    }

    private void sent(Sender.Result result, Player mine) {
        int again = result.statuses[HandIn.ALREADY_ACCEPTED], refused = result.statuses[HandIn.REFUSED];
        String done = (result.total() == 0 ? result.finished ? "The Game Master knows that you have no more tokens." : "" : result.total() + (result.total() == 1 ? " token" : " tokens") + " handed in.")
                + (again == 0 ? "" : "\n" + again + " of them came from another phone before.")
                + (refused == 0 ? "" : "\n" + refused + " of them are not valid.");
        if (result.finished) {
            buzz(DONE);
            show(GREEN, done);
            return;
        }
        buzz(REFUSED);
        String other = toLeader(mine) ? "Your leader's phone" : "The Game Master";
        String rest = "\n\n" + mine.toHandIn().size() + " to hand in are still on this phone.";
        if (result.refusal == Message.NOT_ALLOWED) {
            show(RED, other + " doesn't know you. Scan your leader's code again." + rest);  // G72
        } else if (result.refusal == Message.RECEIVER_PROBLEM) {
            show(RED, other + " could not save. Tell your leader." + rest);
        } else if (result.refusal != 0) {
            show(RED, other + " refused the message (" + result.refusal + ")." + rest);
        } else if (result.problem == null) {
            show(ORANGE, NEW_LEADER);
        } else if (result.problem instanceof Parts.WrongPart && ((Parts.WrongPart) result.problem).unreadable) {
            show(RED, other + " can't read this. " + (toLeader(mine) ? "Scan your leader's code again." : "Is it for another game?") + rest);
        } else {
            show(ORANGE, (done.isEmpty() ? "" : done + "\n\n") + "The connection broke. Go closer and try again." + rest);
        }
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
            if (sending) {  // one message on the screen at a time: "Tap this card again" must not disappear
                show(ORANGE, "Still handing in. Tap the card again after that.");
                return false;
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
