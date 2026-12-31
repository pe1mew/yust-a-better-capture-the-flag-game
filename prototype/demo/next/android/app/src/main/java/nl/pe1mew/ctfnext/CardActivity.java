package nl.pe1mew.ctfnext;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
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

import java.io.IOException;
import java.util.Collections;
import java.util.Locale;

/** What the screens of hunters and leaders share: the camera for a code, the connection to a card, and a line with the result. */
abstract class CardActivity extends Activity implements NfcAdapter.ReaderCallback {
    static final String TAG = "ctfnext";
    static final int GREEN = 0xFF2E7D32, RED = 0xFFC62828, ORANGE = 0xFFE65100, GREY = 0xFF455A64;
    static final String[] TEAMS = {"", "red", "blue", "green", "orange", "yellow", "purple", "pink"};
    /** The same colours as in the GUI app (Look). 0 is for a phone that isn't in a game. */
    private static final int[] TEAM_COLORS = {0xFF9E9E9E, 0xFFC62828, 0xFF1565C0, 0xFF2E7D32, 0xFFF57C00, 0xFFFDD835, 0xFF6A1B9A, 0xFFF48FB1};
    static final long[] DONE = {0, 400}, REFUSED = {0, 80, 100, 80}, HALF = {0, 500, 200, 500, 200, 500};
    /** Not like any of the others: someone may be holding a card at that moment. */
    static final long[] RECEIVED = {0, 60, 60, 60, 60, 60};

    // Once for the whole app: Android can make a new screen while the old one is still handling a card.
    private static final TapGuard guard = new TapGuard();
    /** Held while a card is handled, and while the game changes: a token must not end up in a game that was just left. */
    static final Object busy = new Object();

    private static final int CAMERA = 1, BLUETOOTH = 2;

    static final Sender.Clock CLOCK = new Sender.Clock() {
        @Override
        public long ms() {
            return SystemClock.elapsedRealtime();
        }

        @Override
        public void sleep(long ms) throws InterruptedException {
            Thread.sleep(ms);
        }
    };

    volatile boolean reading;
    private NfcAdapter nfc;
    private PendingIntent comeBack;
    private LinearLayout page;
    private TextView band;
    TextView game, result;
    FrameLayout stage;
    private DecoratedBarcodeView camera;
    private String lastCode;
    private boolean toldNfcOff;

    /** Rows of buttons at the top. */
    abstract void addButtons();

    /** What to do now, when nothing happened yet. */
    abstract String idle();

    /** The answer to what bluetoothAllowed() asked. */
    abstract void bluetoothAnswered(boolean allowed);

    /** The camera saw this code. It goes on until stopCamera(). */
    abstract void scanned(Codes.Code code);

    /** Called on a background thread, with a card that isn't connected yet. Returns false if the same card should simply be tapped again. */
    abstract boolean tapped(Connection found, byte[] uid);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        nfc = NfcAdapter.getDefaultAdapter(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        band = new TextView(this);
        band.setTextSize(26);
        band.setTypeface(Typeface.DEFAULT_BOLD);
        band.setGravity(Gravity.CENTER);
        band.setPadding(16, 28, 16, 28);
        page.addView(band);
        addButtons();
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
    }

    /** The band at the top, in the colour of the team: one phone can be in two teams, with one app for each. team 0: not in a game. */
    final void showTeam(int team, String role) {
        band.setBackgroundColor(TEAM_COLORS[team]);
        band.setTextColor(team == 1 || team == 2 || team == 3 || team == 6 ? Color.WHITE : 0xFF111111);
        band.setText(team == 0 ? role + ": no team" : role + " " + TEAMS[team].toUpperCase(Locale.ROOT));
    }

    /** Makes room for a code or the camera, and returns the largest size at which it is not cut off at the bottom, with a line of text below it. */
    final int square() {
        game.setVisibility(View.GONE);
        int room = page.getHeight() - page.getPaddingTop() - page.getPaddingBottom() - 4 * result.getLineHeight();
        for (int i = 0; i < page.getChildCount(); i++) {
            View child = page.getChildAt(i);
            if (child != game && child != stage && child != result) {
                room -= child.getHeight();
            }
        }
        int width = getResources().getDisplayMetrics().widthPixels;
        return Math.min(width, Math.max(room, width / 2));
    }

    final void emptyStage() {
        stage.removeAllViews();
        game.setVisibility(View.VISIBLE);
    }

    final LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        page.addView(row);
        return row;
    }

    final void button(LinearLayout row, String name, Runnable action) {
        Button button = new Button(this);
        button.setText(name);
        button.setOnClickListener(view -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    }

    final void show(int color, String text) {
        runOnUiThread(() -> {
            result.setBackgroundColor(color);
            result.setText(text);
        });
    }

    final void buzz(long[] pattern) {
        Vibrator vibrator = getSystemService(Vibrator.class);
        if (vibrator != null) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
        }
    }

    final void ask(String question, Runnable yes) {
        new AlertDialog.Builder(this).setMessage(question).setNegativeButton("No", null)
                .setPositiveButton("Yes", (dialog, which) -> yes.run()).show();
    }

    // --- the camera

    final void scanCode() {
        if (camera != null) {
            stopCamera();
            return;
        }
        if (checkSelfPermission("android.permission.CAMERA") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.CAMERA"}, CAMERA);
            return;
        }
        if (page.getHeight() == 0) {  // Android made this screen again while its question about the camera was open
            page.post(this::scanCode);
            return;
        }
        camera = new DecoratedBarcodeView(this);
        camera.setStatusText("");
        camera.getBarcodeView().setDecoderFactory(new DefaultDecoderFactory(Collections.singletonList(BarcodeFormat.QR_CODE)));
        int size = square();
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

    final void stopCamera() {
        if (camera != null) {
            camera.pause();
            camera = null;
            emptyStage();
            askForCards();  // some phones ignored that while the camera was on
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        boolean allowed = results.length > 0;
        for (int each : results) {
            allowed &= each == PackageManager.PERMISSION_GRANTED;
        }
        if (request == BLUETOOTH) {
            bluetoothAnswered(allowed);
        } else if (allowed) {
            scanCode();
        } else {
            show(ORANGE, "Without the camera, the app can't scan the code. You can allow it in the settings of the phone.");
        }
    }

    /** Before Android 12, Bluetooth needs no question. If this asks one, the answer comes in bluetoothAnswered. */
    final boolean bluetoothAllowed(boolean ask, String... permissions) {
        if (Build.VERSION.SDK_INT >= 31) {
            for (String permission : permissions) {
                if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                    if (ask) {
                        requestPermissions(permissions, BLUETOOTH);
                    }
                    return false;
                }
            }
        }
        return true;
    }

    final boolean bluetoothIsOn() {
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        return manager != null && manager.getAdapter() != null && manager.getAdapter().isEnabled();
    }

    static long now() {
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
        scanned(code);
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
            show(GREY, idle());
        }
        askForCards();
        // Safety net: without this, a card tapped while reading is off opens Android's own tag screen.
        comeBack = PendingIntent.getActivity(this, 0,
                new Intent(this, getClass()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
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
        if (guard.stillThere(uid, SystemClock.elapsedRealtime()) || handle(tag, uid)) {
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

    private boolean handle(Tag tag, String uid) {
        Connection found = Connection.to(tag);
        if (found == null) {
            buzz(REFUSED);
            show(RED, "This kind of card can't be used.");
            return true;
        }
        try {
            return tapped(found, tag.getId());
        } finally {
            found.close();
        }
    }

    /** The radio connection to a card, and the card behind it. */
    static final class Connection {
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
