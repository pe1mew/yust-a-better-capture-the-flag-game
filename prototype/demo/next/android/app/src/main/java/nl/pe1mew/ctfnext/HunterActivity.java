package nl.pe1mew.ctfnext;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.NfcA;
import android.nfc.tech.TagTechnology;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;
import com.journeyapps.barcodescanner.DefaultDecoderFactory;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;

/** Tries the hunter's part of the next version on a phone: scan the leader's code, take tokens, and keep them. No handing in yet. */
public class HunterActivity extends Activity implements NfcAdapter.ReaderCallback {
    private static final String TAG = "ctfnext";
    private static final int GREEN = 0xFF2E7D32, RED = 0xFFC62828, ORANGE = 0xFFE65100, GREY = 0xFF455A64;
    private static final String[] TEAMS = {"", "red", "blue", "green", "orange", "yellow", "purple", "pink"};
    private static final String READY = "Hold a card against the back of the phone.";
    private static final String LEFT = "left-";
    private static final long[] TAKEN = {0, 400}, REFUSED = {0, 80, 100, 80}, HALF = {0, 500, 200, 500, 200, 500};

    // Once for the whole app: Android can make a new screen while the old one is still handling a card.
    private static final TapGuard guard = new TapGuard();
    /** Held while a card is handled, and while the game changes: a token must not end up in a game that was just left. */
    private static final Object busy = new Object();
    /** Cards that refused our key. Trying again would count as another failed login on the card (C10). */
    private static final Set<String> otherGame = new HashSet<>();

    private static volatile Player player;

    private volatile boolean reading;
    private File file;
    private NfcAdapter nfc;
    private PendingIntent comeBack;
    private TextView game, result;
    private FrameLayout stage;
    private DecoratedBarcodeView camera;
    private String lastCode;
    private boolean toldNfcOff;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        nfc = NfcAdapter.getDefaultAdapter(this);
        file = new File(getFilesDir(), "player.txt");

        LinearLayout page = new LinearLayout(this), buttons = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        button(buttons, "Scan code", this::scanCode);
        button(buttons, "Leave game", this::askToLeave);
        page.addView(buttons);
        game = new TextView(this);
        game.setTextSize(18);
        game.setPadding(32, 24, 32, 24);
        page.addView(game);
        stage = new FrameLayout(this);
        page.addView(stage);
        result = new TextView(this);
        result.setTextSize(24);
        result.setTextColor(Color.WHITE);
        result.setGravity(Gravity.CENTER);
        result.setPadding(32, 32, 32, 32);
        page.addView(result, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
            return insets;
        });
        page.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        setContentView(page);

        show(GREY, "Scan the code on your leader's phone.");
        forgetOld();
        if (player != null) {
            show(GREY, READY);
        } else if (file.exists()) {
            try {
                player = Player.open(file);
                show(GREY, READY);
            } catch (Player.StorageException e) {
                Log.e(TAG, "saved game", e);
                show(RED, "The saved game can't be read. It is left as it is.");
            }
        }
        showGame();
    }

    private void button(LinearLayout row, String name, Runnable action) {
        Button button = new Button(this);
        button.setText(name);
        button.setOnClickListener(view -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    }

    private void show(int color, String text) {
        runOnUiThread(() -> {
            result.setBackgroundColor(color);
            result.setText(text);
        });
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

    private void buzz(long[] pattern) {
        Vibrator vibrator = getSystemService(Vibrator.class);
        if (vibrator != null) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
        }
    }

    // --- the code of the leader

    private void scanCode() {
        if (camera != null) {
            stopCamera();
            return;
        }
        if (checkSelfPermission("android.permission.CAMERA") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.CAMERA"}, 1);
            return;
        }
        camera = new DecoratedBarcodeView(this);
        camera.setStatusText("");
        camera.getBarcodeView().setDecoderFactory(new DefaultDecoderFactory(Collections.singletonList(BarcodeFormat.QR_CODE)));
        int size = Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels / 2);
        stage.addView(camera, new FrameLayout.LayoutParams(size, size));
        lastCode = null;
        camera.decodeContinuous(found -> {
            if (camera != null && !found.getText().equals(lastCode)) {
                lastCode = found.getText();
                scanned(lastCode);
            }
        });
        camera.resume();
    }

    private void stopCamera() {
        if (camera != null) {
            camera.pause();
            camera = null;
            stage.removeAllViews();
            askForCards();  // some phones ignored that while the camera was on
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            scanCode();
        } else {
            show(ORANGE, "Without the camera, the app can't scan the code. You can allow it in the settings of the phone.");
        }
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    private void scanned(String text) {
        Codes.Code code;
        try {
            code = Codes.read(text, now());
        } catch (Codes.CodeException e) {
            Log.i(TAG, "code refused: " + e.reason);
            switch (e.reason) {
                case NOT_A_CODE: show(ORANGE, "This is not a code of the game."); break;
                case OTHER_VERSION: show(ORANGE, "This code is for another version of the app."); break;
                case WRONG_TIME: show(ORANGE, "This code is too old, or a clock is wrong. Scan the code that is on the screen now."); break;
                default: show(ORANGE, "This code is damaged. Try again.");
            }
            return;
        }
        if (code.kind == Codes.LEADER) {
            show(ORANGE, "This is a code for a leader.");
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
        } catch (Player.StorageException e) {
            Log.e(TAG, "saving", e);
            show(RED, "The phone could not save the game. Scan the code again.");
            reopen();
        }
        showGame();
    }

    private void ask(String question, Runnable yes) {
        new AlertDialog.Builder(this).setMessage(question).setNegativeButton("No", null)
                .setPositiveButton("Yes", (dialog, which) -> yes.run()).show();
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
            } catch (Player.StorageException e) {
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
                } else if (!file.renameTo(new File(getFilesDir(), "damaged-" + System.currentTimeMillis() + ".txt"))) {
                    throw new Player.StorageException("rename", null);
                }
            } catch (Player.StorageException e) {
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
    protected void onResume() {
        super.onResume();
        reading = true;
        if (camera != null) {
            camera.resume();
        }
        if (nfc == null || !nfc.isEnabled()) {
            show(RED, "NFC is off, or this phone doesn't have it.");
            toldNfcOff = true;
            if (nfc == null) {
                return;
            }
        } else if (toldNfcOff) {
            toldNfcOff = false;
            show(GREY, player == null ? "Scan the code on your leader's phone." : READY);
        }
        askForCards();
        // Safety net: without this, a card tapped while reading is off opens Android's own tag screen.
        comeBack = PendingIntent.getActivity(this, 0,
                new Intent(this, HunterActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
        nfc.enableForegroundDispatch(this, comeBack, null, null);
    }

    /** Some phones block NFC for a moment after the camera was used, and then ignore this without telling. So ask twice. */
    private void askForCards() {
        if (reading && nfc != null) {
            startReading.run();
            result.removeCallbacks(startReading);
            result.postDelayed(startReading, 1000);
        }
    }

    // No sound: Android's beep comes when a card is noticed, and players then take it away too early.
    private final Runnable startReading = () -> nfc.enableReaderMode(this, this, NfcAdapter.FLAG_READER_NFC_A
            | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS, null);

    @Override
    protected void onPause() {
        super.onPause();
        reading = false;
        if (camera != null) {
            camera.pause();
        }
        result.removeCallbacks(startReading);
        if (nfc != null) {
            nfc.disableForegroundDispatch(this);
            // Android refuses the line above if it already sees this app as in the background, and would then
            // keep sending every card here, so that no other app gets it. Without this it has nowhere to go.
            if (comeBack != null) {
                comeBack.cancel();
                comeBack = null;
            }
            nfc.disableReaderMode(this);
        }
    }

    /** Called on a background thread for every card. */
    @Override
    public void onTagDiscovered(Tag tag) {
        String uid = Ntag424.hex(tag.getId());
        if (guard.stillThere(uid, SystemClock.elapsedRealtime()) || takeToken(tag, uid)) {
            guard.seen(uid, SystemClock.elapsedRealtime());
            waitUntilGone(tag, uid);
        }
    }

    /** Keeps an eye on a card we are done with, so that we know when it has really been taken away. */
    private void waitUntilGone(Tag tag, String uid) {
        Connection found = Connection.to(tag);
        if (found == null) {
            return;
        }
        try {
            found.radio.connect();
            while (reading) {
                found.card.isGameCard();  // reads only; fails when the card is gone
                guard.seen(uid, SystemClock.elapsedRealtime());
                Thread.sleep(200);
            }
        } catch (IOException | SecurityException | Ntag424.CardException e) {
            // Gone, or lost for a moment: the guard tells the difference when it is found again.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            found.close();
        }
    }

    /** Returns false if the player should simply tap the card again. */
    private boolean takeToken(Tag tag, String uid) {
        Connection found = Connection.to(tag);
        if (found == null) {
            buzz(REFUSED);
            show(RED, "This kind of card can't be used.");
            return true;
        }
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
                Taker.Taken taken = new Taker(mine).take(found.card, tag.getId(), now());
                long ms = SystemClock.elapsedRealtime() - start;
                buzz(TAKEN);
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
            } catch (Player.StorageException e) {
                Log.e(TAG, "saving", e);
                buzz(HALF);
                show(RED, "The phone could not save the token. Tap the same card again.");
                return false;
            } catch (Exception e) {
                Log.e(TAG, "taking", e);
                buzz(REFUSED);
                show(RED, "Something went wrong in the app. Tell your leader.");
            } finally {
                found.close();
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

    /** The radio connection to a card, and the card behind it. */
    private static final class Connection {
        final TagTechnology radio;
        final GameCard card;

        private Connection(TagTechnology radio, GameCard card) {
            this.radio = radio;
            this.card = card;
        }

        /** Null for a kind of card that the game can't use. */
        static Connection to(Tag tag) {
            IsoDep iso = IsoDep.get(tag);
            if (iso != null) {
                return new Connection(iso, new Ntag424Card(link(apdu -> {
                    iso.setTimeout(2000);
                    return iso.transceive(apdu);
                })));
            }
            NfcA simple = NfcA.get(tag);
            // MIFARE Classic cards give another number here; they don't know the commands of an NTAG.
            return simple != null && simple.getSak() == 0 ? new Connection(simple, new Ntag21xCard(link(simple::transceive))) : null;
        }

        /** Android throws a SecurityException when the card was swapped or tapped again. That is a broken connection too. */
        private static Ntag424.Link link(Ntag424.Link radio) {
            return apdu -> {
                try {
                    return radio.transceive(apdu);
                } catch (SecurityException e) {
                    throw new IOException("the card was taken away", e);
                }
            };
        }

        void close() {
            try {
                radio.close();
            } catch (IOException | SecurityException ignored) {
                // The card is already gone.
            }
        }
    }
}
