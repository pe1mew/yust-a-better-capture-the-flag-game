package nl.pe1mew.ctfnext;

import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.google.zxing.WriterException;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Tries the leader's part of the next version on a phone: join, show the code for players, add cards, load tokens, and receive what hunters
 * hand in, by itself, as long as this screen is open (D8).
 *
 * There is no Bluetooth to the Game Master yet. The message to join and its answer go through two files that phone_game.py reads and
 * writes over the USB cable. They are the real messages, encrypted and signed.
 */
public class LeaderActivity extends CardActivity {
    private static final long REFRESH_MS = 30_000, WAIT_MS = 60_000, CONFIRMED_MS = 60_000, CHECK_MS = 2_000;  // J4, and the 60 s of the protocol
    private static final String SCAN = "Scan the leader's code of the Game Master.", LEFT = "leader-left-";
    private static final String QUESTION = "join-question.bin", ANSWER = "join-answer.bin";

    // Once for the whole app, as in CardActivity.
    /** Cards that refused our key. Trying again would count as another failed login on the card (C10). */
    private static final Set<String> otherGame = Collections.synchronizedSet(new HashSet<>());
    private static volatile Leader leader;
    /** The leader said yes to loading before the start (G52). */
    private static volatile boolean early;
    private static volatile boolean adding = true, joining;

    private File file;
    /** The card of another team that the leader said yes to (C14), and until when that counts. */
    private volatile String confirmed = "";
    private volatile long confirmedUntil;
    private int shownRole;
    private BluetoothReceiver receiver;
    /** Whose tokens it receives. */
    private Leader receiving;
    private ExecutorService worker;
    private boolean askedBluetooth;
    /** The last hand-in. On a line of its own: the leader may be holding a card. */
    private String handedIn = "";
    /** Between two looks of keepReceiving, Bluetooth can go off and on again, and what was started before then does nothing any more. */
    private final BroadcastReceiver bluetoothChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF) != BluetoothAdapter.STATE_ON) {
                stopReceiving();
            }
        }
    };

    @Override
    void addButtons() {
        LinearLayout first = row(), second = row();
        button(first, "Scan code", this::scan);
        button(first, "Add cards", () -> mode(true));
        button(first, "Load tokens", () -> mode(false));
        button(second, "Code for hunters", () -> toggleCode(Codes.HUNTER));
        button(second, "Code for receivers", () -> toggleCode(Codes.RECEIVER));
        button(second, "Leave game", this::askToLeave);
    }

    @Override
    String idle() {
        return leader == null ? SCAN : adding ? "Adding cards.\n\nHold an empty card against the back of the phone."
                : "Loading tokens.\n\nHold a card of your team against the back of the phone.";
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        file = new File(getFilesDir(), "leader.txt");
        forgetOld();
        show(GREY, SCAN);
        if (leader == null) {
            open();
        }
        if (leader != null) {
            show(GREY, idle());
        }
        showGame();
    }

    private void open() {
        synchronized (busy) {
            if (leader == null && file.exists()) {
                try {
                    leader = Leader.open(file);
                } catch (GameFile.StorageException e) {
                    Log.e(TAG, "saved game", e);
                    show(RED, "The saved game can't be read. It is left as it is.");
                }
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerReceiver(bluetoothChanged, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
        keepReceiving.run();
    }

    @Override
    protected void onPause() {
        super.onPause();
        hideCode();
        unregisterReceiver(bluetoothChanged);
        result.removeCallbacks(keepReceiving);
        stopReceiving();
    }

    // --- receiving

    /** Starts when this phone leads a team, and again after Bluetooth was off. */
    private final Runnable keepReceiving = new Runnable() {
        @Override
        public void run() {
            Leader mine = leader;
            boolean possible = mine != null && bluetoothIsOn();
            if (receiver != null && (!possible || receiving != mine || receiver.stuck())) {
                stopReceiving();
            }
            if (possible && receiver == null) {
                boolean allowed = bluetoothAllowed(!askedBluetooth, "android.permission.BLUETOOTH_ADVERTISE", "android.permission.BLUETOOTH_CONNECT");
                askedBluetooth = true;
                if (allowed) {
                    receiveFor(mine);
                }
            }
            result.postDelayed(this, CHECK_MS);
        }
    };

    @Override
    void bluetoothAnswered(boolean allowed) {
        showGame();  // keepReceiving goes on
    }

    private void receiveFor(Leader mine) {
        receiving = mine;
        worker = Executors.newFixedThreadPool(2);
        receiver = new BluetoothReceiver(new Receiver(message -> {
            Leader.Received received = mine.receive(message);
            runOnUiThread(() -> received(received, mine));
            return received;
        }, worker), score -> Announcement.uuid(Announcement.LEADER_RECEIVES, mine.joined.team, mine.gameId(), score), mine.score(), this::showGame);
        receiver.start(this);
        showGame();
    }

    private void stopReceiving() {
        if (receiver != null) {
            receiver.stop();
            worker.shutdown();  // what came in completely is still saved
            receiver = null;
            receiving = null;
            showGame();
        }
    }

    private void received(Leader.Received received, Leader mine) {
        if (leader != mine) {
            return;  // this phone just left that game
        }
        String time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date()) + "  ";
        if (received.reason == 0) {
            int[] counts = new int[4];
            for (int status : received.statuses) {
                counts[status]++;
            }
            Log.i(TAG, "received " + received.statuses.length + " tokens, refused " + counts[HandIn.REFUSED]);
            buzz(RECEIVED);
            handedIn = time + "a hunter handed in " + received.statuses.length + (received.statuses.length == 1 ? " token." : " tokens.")
                    + (counts[HandIn.ALREADY_ACCEPTED] == 0 ? "" : " " + counts[HandIn.ALREADY_ACCEPTED] + " came from another hunter before.")
                    + (counts[HandIn.REFUSED] == 0 ? "" : " " + counts[HandIn.REFUSED] + " are not valid.");
        } else {
            Log.w(TAG, "a message was refused: " + received.reason, received.problem);
            if (received.reason == Message.RECEIVER_PROBLEM) {
                buzz(RECEIVED);
                handedIn = time + "THE TOKENS OF A HUNTER COULD NOT BE SAVED. Free some space, and let the hunter try again.";
            } else if (received.reason == Message.NOT_ALLOWED) {
                handedIn = time + "a player with an old code, or of another team, tried to hand in. Hunters of your team can scan your code again.";
            }  // the rest is a stranger, or a damaged message that is sent again
        }
        if (receiver != null && receiving == mine) {
            receiver.score(mine.score());
        }
        showGame();
    }

    private String receivingState() {
        return receiver != null ? receiver.problem() == null ? "Hunters can hand in now." : "Hunters can't hand in: " + receiver.problem() + "."
                : bluetoothIsOn() ? "Hunters can't hand in: the app may not use Bluetooth. You can allow it in the settings of the phone."
                : "Hunters can't hand in: Bluetooth is off.";
    }

    private void showGame() {
        runOnUiThread(this::showGameNow);
    }

    private void showGameNow() {
        Leader now = leader;
        String text = "Not in a game";
        if (now != null) {
            DateFormat time = DateFormat.getTimeInstance(DateFormat.SHORT);
            int half = now.unfinished().size(), left = now.left();
            text = "Leader " + (now.joined.leader + 1) + " of team " + TEAMS[now.joined.team] + ", game " + now.gameId()
                    + "\n" + time.format(new Date(now.joined.start * 1000)) + " to " + time.format(new Date(now.joined.end * 1000))
                    + "\nCards: " + now.cards() + "   Tokens made: " + now.issued() + (left < 0 ? "" : "   Left: " + left)
                    + (half == 0 ? "" : "\nNot finished: " + half + ". Tap the same card again if you have it.")
                    + "\nFrom hunters: " + now.score() + "\n" + receivingState() + (handedIn.isEmpty() ? "" : "\n" + handedIn);
        }
        game.setText(text);
    }

    private void mode(boolean add) {
        adding = add;
        confirmed = "";
        hideCode();
        show(GREY, idle());
    }

    // --- joining

    private void scan() {
        hideCode();
        scanCode();
    }

    @Override
    void scanned(Codes.Code code) {
        if (code.kind != Codes.LEADER) {
            show(ORANGE, "This is a code for a player. Open CTF hunter for that.");
            return;
        }
        stopCamera();
        if (file.exists()) {
            show(ORANGE, "You are in a game already. Leave that one first.");
        } else if (!joining) {
            joining = true;
            show(GREY, "Asking the Game Master ...");
            new Thread(() -> {
                try {
                    join(code);
                } finally {
                    joining = false;
                    showGame();
                }
            }).start();
        }
    }

    private void join(Codes.Code code) {
        try {
            Message message = Message.join(code, new KeystoreIdentity());
            Joined joined = Joined.read(ask(message));
            if (joined == null) {
                show(RED, "Another phone used this code. Ask the Game Master for a new one.");
                return;
            }
            synchronized (busy) {
                leader = Leader.join(file, joined, code.masterKey, getFilesDir());
                early = false;
                otherGame.clear();
            }
            Log.i(TAG, "joined as leader");
            show(GREEN, "You lead team " + TEAMS[joined.team] + ".\n\n" + idle());
        } catch (Message.Refusal e) {
            Log.i(TAG, "refused: " + e.reason);
            show(RED, "The Game Master refused the message (" + e.reason + ").");
        } catch (GameFile.StorageException e) {
            Log.e(TAG, "saving", e);
            show(RED, "The phone could not save the game, or can't read how many tokens it made before. Scan the code again. If that "
                    + "doesn't help, the Game Master must replace the leader.");
            open();  // if only the very last step failed, the game is there after all
        } catch (IOException e) {
            Log.i(TAG, "no answer: " + e.getMessage());
            show(ORANGE, "No answer from the Game Master. Scan the code again. If there is none any more, the Game Master must "
                    + "replace the leader.");
        } catch (GeneralSecurityException | Codes.CodeException | RuntimeException e) {
            Log.e(TAG, "joining", e);
            show(RED, "Something went wrong while joining. Scan the code again.");
        }
    }

    /** Stands in for Bluetooth: puts the message in a file, and waits until the answer to it is there. */
    private byte[] ask(Message message) throws IOException, Message.Refusal {
        File folder = getExternalFilesDir(null);
        if (folder == null) {
            throw new IOException("no shared storage");
        }
        File question = new File(folder, QUESTION), answer = new File(folder, ANSWER), temporary = new File(folder, QUESTION + ".tmp");
        Files.deleteIfExists(answer.toPath());
        Files.write(temporary.toPath(), message.bytes);
        Files.move(temporary.toPath(), question.toPath(), StandardCopyOption.REPLACE_EXISTING);
        try {
            for (long until = SystemClock.elapsedRealtime() + WAIT_MS; SystemClock.elapsedRealtime() < until; SystemClock.sleep(200)) {
                if (answer.exists()) {
                    try {
                        return message.openAnswer(Files.readAllBytes(answer.toPath()));
                    } catch (GeneralSecurityException e) {
                        Log.i(TAG, "not the answer to this message");  // go on until the time is over
                    }
                }
            }
            throw new IOException("nothing came in time");
        } finally {
            Files.deleteIfExists(question.toPath());
            Files.deleteIfExists(answer.toPath());
        }
    }

    // --- the code for players

    private void toggleCode(int role) {
        boolean hide = shownRole == role;
        hideCode();
        if (hide) {
            return;
        }
        if (leader == null) {
            show(GREY, SCAN);
            return;
        }
        stopCamera();
        shownRole = role;
        show(GREY, role == Codes.HUNTER ? "All hunters of your team scan this code." : "Receivers of your team scan this code.");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);  // no picture of it in a screenshot or the list of apps
        refresh.run();
    }

    /** J4: a new code every 30 seconds, and only while the leader asks for it. */
    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            Leader now = leader;
            if (shownRole == 0 || now == null) {
                return;
            }
            try {
                ImageView picture = new ImageView(LeaderActivity.this);
                int size = Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels * 3 / 5);
                picture.setImageBitmap(draw(now.playerCode(shownRole, now()), size));
                picture.setScaleType(ImageView.ScaleType.CENTER);
                stage.removeAllViews();
                stage.addView(picture, new FrameLayout.LayoutParams(size, size));
                brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL);
            } catch (GeneralSecurityException | WriterException e) {
                Log.e(TAG, "code", e);
                show(RED, "The code can't be shown.");
            }
            result.postDelayed(this, REFRESH_MS);
        }
    };

    /** Whole pixels for every square, and the white edge of 4 squares that a scanner needs. */
    private static Bitmap draw(String text, int size) throws WriterException {
        ByteMatrix squares = Encoder.encode(text, ErrorCorrectionLevel.L).getMatrix();
        int count = squares.getWidth() + 8, each = Math.max(1, size / count);
        Bitmap picture = Bitmap.createBitmap(count * each, count * each, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < picture.getHeight(); y++) {
            for (int x = 0; x < picture.getWidth(); x++) {
                int column = x / each - 4, row = y / each - 4;
                boolean inside = column >= 0 && row >= 0 && column < squares.getWidth() && row < squares.getHeight();
                picture.setPixel(x, y, inside && squares.get(column, row) == 1 ? Color.BLACK : Color.WHITE);
            }
        }
        return picture;
    }

    private void hideCode() {
        result.removeCallbacks(refresh);
        if (shownRole != 0) {
            shownRole = 0;
            stage.removeAllViews();
            brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            show(GREY, idle());
        }
    }

    private void brightness(float value) {
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.screenBrightness = value;
        getWindow().setAttributes(window);
    }

    // --- leaving

    private void askToLeave() {
        if (!file.exists()) {
            return;
        }
        Leader mine = leader;
        if (mine == null) {
            ask("Leave the saved game, which can't be read? To lead this team again, the Game Master must replace the leader.", this::leave);
            return;
        }
        int half = mine.unfinished().size(), tokens = mine.score();
        ask("Stop leading team " + TEAMS[mine.joined.team] + "? This phone can't add cards or load tokens after that."
                + (tokens == 0 ? "" : "\n\nThis phone has " + tokens + " tokens of hunters. It can't hand them in to the Game Master yet.")
                + (half == 0 ? "" : "\n\n" + half + " of the cards you tapped are not finished. Tap those again first, or take them to the Game Master."), this::leave);
    }

    private void leave() {
        hideCode();
        synchronized (busy) {
            stopReceiving();
            try {
                if (leader != null) {
                    leader.leave(getFilesDir());
                } else {
                    Leader.leaveDamaged(file, getFilesDir(), now());
                }
                leader = null;
                handedIn = "";
                early = false;
                confirmed = "";
                otherGame.clear();
                show(GREY, SCAN);
            } catch (GameFile.StorageException e) {
                Log.e(TAG, "leaving", e);
                show(RED, "The phone could not leave the game.");
            }
        }
        showGame();
    }

    /** The number of tokens made is needed until the game is over; receipts are kept a day longer, as tokens are (T8). */
    private void forgetOld() {
        String[] names = getFilesDir().list((folder, name) -> name.matches(LEFT + "\\d+-.*\\.txt"));
        for (String name : names == null ? new String[0] : names) {
            if (now() > Long.parseLong(name.split("-")[2]) + 24 * 3600 && !new File(getFilesDir(), name).delete()) {
                Log.e(TAG, "an old game could not be removed");
            }
        }
    }

    // --- cards

    @Override
    boolean tapped(Connection found, byte[] cardUid) {
        String uid = Ntag424.hex(cardUid);
        synchronized (busy) {
            Leader mine = leader;
            if (mine == null) {
                show(GREY, SCAN);
                return true;
            }
            if (otherGame.contains(uid)) {
                refused(Taker.Reason.OTHER_GAME, uid);
                question("This card belonged to another game. Has the Game Master prepared it again?", () -> otherGame.remove(uid));
                return true;
            }
            boolean add = adding;
            long start = SystemClock.elapsedRealtime();
            try {
                found.radio.connect();
                TeamCards cards = new TeamCards(mine);
                String text;
                if (add) {
                    text = cards.add(found.card, cardUid, now(), confirmed.equals(uid) && start < confirmedUntil) ? "Card added to your team." : "This card was counted already.";
                    confirmed = "";
                } else {
                    cards.load(found.card, cardUid, now(), early);
                    text = "The card carries a token.\n\nGive it to a carrier.";
                }
                long ms = SystemClock.elapsedRealtime() - start;
                buzz(DONE);
                Log.i(TAG, (add ? "added in " : "loaded in ") + ms + " ms");
                show(GREEN, text + "\n\n" + ms + " ms");
            } catch (Taker.Refused e) {
                Log.i(TAG, "refused: " + e.reason);
                if (e.reason == Taker.Reason.OTHER_GAME) {
                    otherGame.add(uid);
                }
                refused(e.reason, uid);
            } catch (IOException | SecurityException | Ntag424.CardException e) {
                // Android throws a SecurityException when the card was swapped or tapped again.
                boolean half = mine.unfinished().contains(uid);
                Log.i(TAG, "connection lost after " + (SystemClock.elapsedRealtime() - start) + " ms, not finished: " + half + ", " + e);
                buzz(half ? HALF : REFUSED);
                if (e instanceof Ntag424.CardException) {  // it answered, but doesn't do what it must: every try can use up a number
                    show(RED, "The card gave an error. Try it once more. If it happens again, don't use this card.");
                    return false;
                }
                show(half ? RED : ORANGE, half ? "Tap this card again!\n\nIt isn't finished. Hold the SAME card against the phone until it "
                        + "vibrates." : "Card moved too early.\n\nHold it still until the phone vibrates.");
                return false;
            } catch (GameFile.StorageException e) {
                Log.e(TAG, "saving", e);
                buzz(HALF);
                show(RED, "The phone could not save this. Tap the same card again.");
                return false;
            } catch (Exception e) {
                Log.e(TAG, "card", e);
                buzz(REFUSED);
                show(RED, "Something went wrong in the app.");
            } finally {
                showGame();
            }
        }
        return true;
    }

    private void refused(Taker.Reason reason, String uid) {
        buzz(REFUSED);
        switch (reason) {
            case NOT_GAME: show(RED, "This is not a card of the game. If it was, the Game Master must prepare it again."); break;
            case OTHER_GAME: show(RED, "This card belongs to another game."); break;
            case NO_TEAM: show(ORANGE, "This card has no team yet. Add it to your team first."); break;
            case HAS_TOKEN: show(ORANGE, "This card already carries a token."); break;
            case LIMIT: show(ORANGE, "You have handed out all your tokens."); break;
            case OVER: show(ORANGE, "The game is over."); break;
            case IS_COPY: show(RED, "This token was copied from another card. Take the card to the Game Master."); break;
            case NOT_VALID: show(RED, "The token on this card is not valid. Take the card to the Game Master."); break;
            case NOT_STARTED:
                show(ORANGE, "The game hasn't started yet.");
                question("The game hasn't started yet. Load tokens already?", () -> early = true);
                break;
            case OTHER_TEAM:
                show(ORANGE, "This card is from another team.");
                if (adding) {
                    question("This card is from another team. Add it to your team?", () -> {
                        confirmed = uid;
                        confirmedUntil = SystemClock.elapsedRealtime() + CONFIRMED_MS;
                    });
                }
                break;
            default: show(RED, "There is something unknown on this card. Take it to the Game Master.");
        }
    }

    /** What the yes allows starts with the next tap. */
    private void question(String text, Runnable yes) {
        runOnUiThread(() -> {
            if (reading && !isFinishing()) {
                ask(text, () -> {
                    yes.run();
                    show(GREY, "Take the card away, and tap it again.");
                });
            }
        });
    }
}
