package nl.pe1mew.ctfnext;

import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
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
import java.security.GeneralSecurityException;
import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Tries the leader's part of the next version on a phone: join, show the code for players, add cards, load tokens, receive what hunters
 * hand in, by itself, as long as this screen is open (D8), and hand that in to the Game Master.
 */
public class LeaderActivity extends CardActivity {
    private static final long REFRESH_MS = 30_000, CONFIRMED_MS = 60_000, CHECK_MS = 2_000;  // J4
    private static final String SCAN = "Scan the leader's code of the Game Master.", LEFT = "leader-left-";
    private static final String TALKING = "Talking to the Game Master ...\n\nStay close.";
    private static final String REPLACED = "Another phone leads this team now.";

    // Once for the whole app, as in CardActivity.
    /** Cards that refused our key. Trying again would count as another failed login on the card (C10). */
    private static final Set<String> otherGame = Collections.synchronizedSet(new HashSet<>());
    private static volatile Leader leader;
    /** The leader said yes to loading before the start (G52). */
    private static volatile boolean early;
    private static volatile boolean adding = true;
    /** This phone is talking to the Game Master. Hunters wait until that is done, so that no token comes in between unnoticed. */
    private static volatile boolean visiting;
    private static volatile Sender visitor;
    /** Why hunters can't hand in, as far as the screen said it large. */
    private String toldProblem;
    /** What came of it, for a screen that Android made meanwhile. */
    private static volatile String outcome = "";
    private static volatile int outcomeColor;

    private File file;
    private Chooser chooser;
    /** What to do once the Game Master was found. */
    private Visit planned;
    /** The card of another team that the leader said yes to (C14), and until when that counts. */
    private volatile String confirmed = "";
    private volatile long confirmedUntil;
    private int shownRole;
    private BluetoothReceiver receiver;
    /** Whose tokens it receives. */
    private Leader receiving;
    private ExecutorService worker;
    private boolean askedBluetooth;
    /** This screen came while another one was talking to the Game Master. */
    private boolean late;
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
        LinearLayout first = row(), second = row(), third = row();
        button(first, "Scan code", this::scan);
        button(first, "Add cards", () -> mode(true));
        button(first, "Load tokens", () -> mode(false));
        button(second, "Code for hunters", () -> toggleCode(Codes.HUNTER));
        button(second, "Code for receivers", () -> toggleCode(Codes.RECEIVER));
        button(second, "Leave game", this::askToLeave);
        button(third, "Hand in to Game Master", this::handIn);
        button(third, "Hunted or hunters", this::changeKind);
    }

    @Override
    String idle() {
        return leader == null ? SCAN : leader.replaced() ? REPLACED : adding ? "Adding cards.\n\nHold an empty card against the back of the phone."
                : "Loading tokens.\n\nHold a card of your team against the back of the phone.";
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        file = new File(getFilesDir(), "leader.txt");
        chooser = new Chooser(this, this::visit, this::notChosen);
        forgetOld();
        show(GREY, SCAN);
        if (leader == null) {
            open();
        }
        if (leader != null) {
            show(GREY, idle());
        }
        late = visiting;
        if (late) {
            show(GREY, TALKING);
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
        chooser.resumed();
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

    @Override
    protected void onDestroy() {
        super.onDestroy();
        chooser.stop();
    }

    // --- receiving

    /** Starts when this phone leads a team, and again after Bluetooth was off. */
    private final Runnable keepReceiving = new Runnable() {
        @Override
        public void run() {
            Leader mine = leader;
            if (late && !visiting) {
                late = false;
                show(outcomeColor, outcome);
                showGame();
            }
            boolean possible = mine != null && !mine.replaced() && !visiting && bluetoothIsOn();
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
        Visit visit = planned;
        planned = null;
        if (visit != null && allowed) {
            find(visit);
        } else if (visit != null) {
            show(ORANGE, "Without this permission, the app can't reach the Game Master. You can allow it in the settings of the phone.");
        }
        showGame();  // keepReceiving goes on
    }

    private void receiveFor(Leader mine) {
        receiving = mine;
        worker = Executors.newFixedThreadPool(2);
        receiver = new BluetoothReceiver(new Receiver(message -> {
            Leader.Received received = mine.receive(message);
            runOnUiThread(() -> received(received, mine));
            return received;
        }, worker), score -> Announcement.uuid(Announcement.LEADER_RECEIVES, mine.joined.team, mine.gameId(), score), mine.score(), this::receiverChanged);
        receiver.start(this);
        showGame();
    }

    /**
     * Comes on the main thread. A problem is also shown large, once: without that, hunters stand there and nobody knows why. But never over
     * a result that the leader must read: then it waits, and only the line above says it.
     */
    private void receiverChanged() {
        String problem = receiver == null ? null : receiver.problem(), shown = result.getText().toString();
        if (problem != null && !problem.equals(toldProblem) && shownRole == 0 && shown.equals(idle())) {
            toldProblem = problem;
            show(ORANGE, largeProblem(problem));
        } else if (problem == null && toldProblem != null) {
            if (shown.equals(largeProblem(toldProblem))) {
                show(GREY, idle());
            }
            toldProblem = null;
        }
        showGame();
    }

    private static String largeProblem(String problem) {
        return "Hunters can't hand in to this phone: " + problem + "."
                + (problem.equals(BluetoothReceiver.BUSY) ? "\n\nLet another phone lead, or try again later." : "");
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
                show(RED, handedIn);
            } else if (received.reason == Message.NOT_ALLOWED) {
                handedIn = time + "a player with an old code, or of another team, tried to hand in. Hunters of your team can scan your code again.";
            }  // the rest is a stranger, or a damaged message that is sent again
        }
        if (receiver != null && receiving == mine) {
            receiver.score(mine.score());
        }
        if (shownRole != 0 && received.reason != Message.RECEIVER_PROBLEM && !handedIn.isEmpty()) {  // the code hides the line above it
            show(GREY, handedIn);
        }
        showGame();
    }

    private String receivingState() {
        return leader != null && leader.replaced() ? REPLACED : visiting ? "Hunters can hand in again when this is done." : receiver != null ? receiver.problem() == null ? "Hunters can hand in now." : "Hunters can't hand in: " + receiver.problem() + "."
                : bluetoothAllowed(false, "android.permission.BLUETOOTH_ADVERTISE", "android.permission.BLUETOOTH_CONNECT") && bluetoothIsOn()
                ? "Hunters can hand in in a moment." : bluetoothIsOn() ? "Hunters can't hand in: the app may not use Bluetooth. You can allow it in the settings of the phone."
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
                    + "\nYour team: " + (now.kind() == 0 ? "not chosen" : now.kind() == Leader.HUNTED ? "hunted" : "hunters")
                    + (now.kind() == 0 || now.kindTold() ? "" : " (the Game Master doesn't know yet)")
                    + "\nFrom hunters: " + now.score() + "   To hand in: " + now.toHandIn() + "\n" + receivingState() + (handedIn.isEmpty() ? "" : "\n" + handedIn);
        }
        game.setText(text);
        game.setTextColor(receiver != null && receiver.problem() != null ? RED : 0xFF616161);
        showTeam(now == null || now.replaced() ? 0 : now.joined.team, now != null && now.replaced() ? "REPLACED" : "LEADER");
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
        } else if (!busyWithMaster()) {
            Consumer<Boolean> join = hunted -> find(Visit.join(code, hunted, file, getFilesDir()));
            if (code.teamKind == 0) {
                askKind(join);
            } else {
                confirmKind(code.teamKind == Leader.HUNTED, join);
            }
        }
    }

    private void askKind(Consumer<Boolean> chosen) {
        new AlertDialog.Builder(this).setMessage("Is your team hunted, or are you hunters?").setNeutralButton("Cancel", null)
                .setNegativeButton("We are hunted", (dialog, which) -> chosen.accept(true))
                .setPositiveButton("We are hunters", (dialog, which) -> chosen.accept(false)).show();
    }

    /** D4: the Game Master chose, or an earlier leader, and this leader can change it. What the leader says here is told to the Game Master. */
    private void confirmKind(boolean hunted, Consumer<Boolean> chosen) {
        new AlertDialog.Builder(this).setMessage("Your team is set to " + (hunted ? "hunted" : "hunters") + ". Is that right?")
                .setNeutralButton("Cancel", null).setPositiveButton("Yes", (dialog, which) -> chosen.accept(hunted))
                .setNegativeButton(hunted ? "No, we are hunters" : "No, we are hunted", (dialog, which) -> chosen.accept(!hunted)).show();
    }

    // --- to the Game Master

    private boolean busyWithMaster() {
        if (visiting) {
            show(ORANGE, "Still talking to the Game Master. Wait until that is done.");
        }
        return visiting || chooser.looking();
    }

    /** Null, with a message on the screen, if this phone leads no team. */
    private Leader leading() {
        Leader mine = leader;
        if (mine == null || mine.replaced()) {
            show(GREY, mine == null ? SCAN : REPLACED);
            return null;
        }
        return mine;
    }

    private void changeKind() {
        hideCode();
        stopCamera();
        Leader now = busyWithMaster() ? null : leading();
        if (now == null) {
            return;
        }
        if (now.kindIsFixed(now())) {
            int kind = now.kind();
            ask(fixed(kind) + "\n\nTell the Game Master again?", () -> choose(kind));
        } else {
            askKind(hunted -> choose(hunted ? Leader.HUNTED : Leader.HUNTERS));
        }
    }

    private static String fixed(int kind) {
        return "Your team is " + (kind == Leader.HUNTED ? "hunted" : "hunters") + ". That can't change after the start of the game.";
    }

    private void choose(int kind) {
        Leader mine = leading();
        if (mine == null || busyWithMaster()) {  // the question can have been open for a while
            return;
        }
        try {
            if (!mine.chooseKind(kind, now())) {
                show(ORANGE, fixed(mine.kind()));
                return;
            }
        } catch (GameFile.StorageException e) {
            Log.e(TAG, "saving", e);
            show(RED, "The phone could not save this. Try again.");
            return;
        }
        showGame();
        find(Visit.of(mine, false));
    }

    private void handIn() {
        hideCode();
        stopCamera();
        if (visiting) {
            ask("Stop? What the Game Master didn't confirm stays on this phone.", () -> {
                Sender talking = visitor;
                if (talking != null && visiting) {
                    talking.stop();
                }
            });
            return;
        }
        Leader mine = leading();
        if (mine == null || busyWithMaster()) {
            return;
        }
        if (mine.kind() == Leader.HUNTED && mine.score() == 0 && !mine.kindTold()) {
            find(Visit.of(mine, false));
        } else if (mine.kind() == Leader.HUNTED && mine.score() == 0) {
            show(GREY, "Your team is hunted, so the receivers hand in to the Game Master. You have no tokens of hunters.");
        } else {
            find(Visit.of(mine, true));
        }
    }

    private void find(Visit visit) {
        if (busyWithMaster()) {
            return;
        }
        if (!bluetoothIsOn()) {
            show(ORANGE, "Bluetooth is off. Turn it on, and try again.");
            return;
        }
        planned = visit;
        if (bluetoothAllowed(true, "android.permission.BLUETOOTH_ADVERTISE", "android.permission.BLUETOOTH_CONNECT")) {
            show(GREY, "Go to the Game Master.\n\nYour phone asks if it may connect. Press OK.");  // G79
            if (visit.handsIn()) {
                chooser.ask(visit.gameId(), 0, Announcement.MASTER_RECEIVES);
            } else {
                chooser.ask(visit.gameId(), 0, Announcement.MASTER_JOIN, Announcement.MASTER_RECEIVES);
            }
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == Chooser.REQUEST) {
            chooser.answered(result, data);
        }
    }

    private void notChosen(Chooser.Failure why) {
        Log.i(TAG, "nobody chosen: " + why);
        Visit visit = planned;
        planned = null;
        switch (why) {
            case CANCELLED: show(GREY, "Nothing was sent to the Game Master."); break;
            case NOT_FOUND: show(ORANGE, "The Game Master is not found. " + (visit != null && visit.handsIn() ? "Ask to choose Receive tokens there."
                    : "It must have Bluetooth on.") + " Go closer and try again.\n\nIf that doesn't help, switch on location: some phones need that "
                    + "for Bluetooth."); break;
            default: show(RED, "This phone can't choose another phone.");
        }
    }

    private void visit(BluetoothDevice master) {
        Visit visit = planned;
        planned = null;
        if (visiting) {
            return;
        }
        if (visit == null) {  // Android closed this app while its own screen was open
            chooser.forget();
            show(ORANGE, "The app was closed meanwhile. Try again.");
            return;
        }
        boolean joining = visit.leader() == null;
        visiting = true;
        stopReceiving();
        hideCode();
        show(GREY, TALKING);
        Sender now = visitor = new Sender(() -> new BluetoothRadio(getApplicationContext(), master), CLOCK);
        now.cantRead = () -> show(ORANGE, "The Game Master can't read this. Is it for another game?\n\nStill trying ...");
        new Thread(() -> {
            try {
                long start = SystemClock.elapsedRealtime();
                Sender.Result done = now.send(visit.by(new KeystoreIdentity()));
                Log.i(TAG, "the Game Master took " + (SystemClock.elapsedRealtime() - start) + " ms: joining " + joining + ", " + done.total()
                        + " tokens, finished " + done.finished + ", refusal " + done.refusal, done.problem);
                visited(done, visit, joining);
            } catch (InterruptedException e) {
                tell(GREY, joining && visit.leader() != null ? "Stopped, but you lead the team now. Press Hunted or hunters to tell the Game Master "
                        + "which you are." : "Stopped.");
            } catch (GameFile.StorageException e) {
                Log.e(TAG, "saving", e);
                buzz(REFUSED);
                tell(RED, joining && visit.leader() == null ? "The phone could not save the game, or can't read how many tokens it made before. "
                        + "Scan the code again. If that doesn't help, the Game Master must replace the leader."
                        : "The phone could not save what the Game Master answered. Try again.");
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                Log.e(TAG, "at the Game Master", e);
                buzz(REFUSED);
                tell(RED, "Something went wrong in the app. Try again.");
            } finally {
                if (joining) {
                    joined(visit.leader());
                }
                visiting = false;
                chooser.forget();
                runOnUiThread(() -> {
                    if (reading) {
                        result.removeCallbacks(keepReceiving);
                        keepReceiving.run();
                    }
                    showGame();
                });
            }
        }).start();
    }

    /** Also if the connection broke or was stopped after joining. */
    private void joined(Leader mine) {
        synchronized (busy) {
            leader = mine;
            early = false;
            otherGame.clear();
        }
        if (mine == null && file.exists()) {
            open();  // only the very last step of saving failed, so the game is there after all
        }
    }

    /** The result of talking to the Game Master, also for a screen that comes later. */
    private void tell(int color, String text) {
        outcomeColor = color;
        outcome = text;
        show(color, text);
    }

    private void visited(Sender.Result done, Visit visit, boolean joining) {
        Leader mine = visit.leader();
        buzz(done.finished ? DONE : REFUSED);
        if (mine != null && mine.replaced()) {
            tell(RED, REPLACED);  // N1
        } else if (visit.refused()) {
            tell(RED, "Another phone used this code. Ask the Game Master for a new one.");
        } else if (joining && mine != null) {
            tell(GREEN, "You lead team " + TEAMS[mine.joined.team] + "." + (done.finished ? "" : "\n\nThe Game Master doesn't know yet whether you are "
                    + "hunted. Press Hunted or hunters to tell it."));
        } else if (done.finished) {
            int again = done.statuses[HandIn.ALREADY_ACCEPTED], refused = done.statuses[HandIn.REFUSED];
            tell(GREEN, !visit.handsIn() ? "The Game Master knows what kind of team you are." : done.total() == 0
                    ? "The Game Master knows that you have no tokens." : done.total() + (done.total() == 1 ? " token" : " tokens") + " handed in."
                    + (again == 0 ? "" : "\n" + again + " of them were handed in by another phone before.")
                    + (refused == 0 ? "" : "\n" + refused + " of them are not valid."));
        } else if (done.refusal == Message.RECEIVER_PROBLEM) {
            tell(RED, "The Game Master could not save. Tell the Game Master.");
        } else if (done.refusal != 0) {
            tell(RED, "The Game Master refused the message (" + done.refusal + ").");
        } else if (done.problem instanceof Parts.WrongPart && ((Parts.WrongPart) done.problem).unreadable) {
            tell(RED, "The Game Master can't read this. Is it for another game?");
        } else {
            tell(ORANGE, "The connection broke. Go closer and try again.");
        }
    }

    // --- the code for players

    private void toggleCode(int role) {
        boolean hide = shownRole == role;
        hideCode();
        if (hide || leading() == null || busyWithMaster()) {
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
            if (now.replaced()) {
                hideCode();
                return;
            }
            try {
                ImageView picture = new ImageView(LeaderActivity.this);
                int size = square();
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
            emptyStage();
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
        if (!file.exists() || busyWithMaster()) {
            return;
        }
        Leader mine = leader;
        if (mine == null) {
            ask("Leave the saved game, which can't be read? To lead this team again, the Game Master must replace the leader.", this::leave);
            return;
        }
        int half = mine.unfinished().size(), tokens = mine.toHandIn();
        ask("Stop leading team " + TEAMS[mine.joined.team] + "? This phone can't add cards or load tokens after that."
                + (tokens == 0 ? "" : "\n\nThis phone has " + tokens + " tokens that are not handed in to the Game Master yet, and can't do that later.")
                + (half == 0 ? "" : "\n\n" + half + " of the cards you tapped are not finished. Tap those again first, or take them to the Game Master."), this::leave);
    }

    private void leave() {
        if (busyWithMaster()) {  // the question can have been open for a while
            return;
        }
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
                toldProblem = null;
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
            if (mine.replaced()) {  // G47
                show(GREY, REPLACED);
                return true;
            }
            if (visiting) {  // one message on the screen at a time
                show(ORANGE, "Still talking to the Game Master. Tap the card again after that.");
                return false;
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
