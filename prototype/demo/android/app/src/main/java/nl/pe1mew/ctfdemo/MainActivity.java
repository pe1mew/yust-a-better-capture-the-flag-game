package nl.pe1mew.ctfdemo;

import android.app.Activity;
import android.app.PendingIntent;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

import org.json.JSONObject;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One screen: scan the Master's setup QR, join, tap cards to take their token, and hand the tokens in. */
public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {
    private static final int GREEN = Color.rgb(27, 120, 55), RED = Color.rgb(180, 40, 30),
            ORANGE = Color.rgb(170, 95, 0), GREY = Color.rgb(80, 80, 80);

    private static final String TAG = "ctfdemo";

    private TextView status, details, count;
    private SharedPreferences saved;
    private NfcAdapter nfc;
    private volatile Capture capture;
    private volatile byte[] masterKey, teamKey;
    private volatile int team;
    private Button handInButton;
    private volatile MessageServer server;
    private volatile byte[] invite;
    private volatile boolean checkNext;  // only look at the next card
    private final TapGuard guard = new TapGuard();
    private volatile boolean reading;  // this screen is in front
    private volatile int role;
    private static final int ASK_BLUETOOTH = 7;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        saved = getSharedPreferences("demo", MODE_PRIVATE);
        nfc = NfcAdapter.getDefaultAdapter(this);

        int space = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(space, space, space, space);
        status = new TextView(this);
        status.setTextSize(26);
        status.setTextColor(Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setPadding(space, 2 * space, space, 2 * space);
        details = new TextView(this);
        details.setTextSize(18);
        details.setPadding(0, space, 0, space);
        count = new TextView(this);
        count.setTextSize(18);
        count.setPadding(0, 0, 0, space);
        Button scan = new Button(this);
        scan.setText("Scan setup QR");
        scan.setOnClickListener(v -> new IntentIntegrator(this)
                .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                .setPrompt("Scan the QR on the Master")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .initiateScan());
        page.addView(status);
        page.addView(details);
        page.addView(count);
        handInButton = new Button(this);
        handInButton.setOnClickListener(v -> {
            if (server == null) {
                talkToMaster();
            } else {
                stopTalking();
                showReady();
            }
        });
        page.addView(handInButton);
        LinearLayout.LayoutParams below = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        below.topMargin = space;  // keep the buttons apart, so that nobody presses the wrong one
        page.addView(scan, below);
        Button check = new Button(this);
        check.setText("Check a card");
        check.setOnClickListener(v -> {
            Log.i(TAG, "check pressed");
            show(GREY, "Check a card", "Hold a card against the phone. Nothing is taken from it.");
            checkNext = true;  // after showing that, because a card that is still there answers at once
        });
        page.addView(check, new LinearLayout.LayoutParams(below));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        // Recent Android versions draw apps behind the status bar unless they make room for it.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        scroll.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);  // dark icons on our light page
        setContentView(scroll);

        String setup = saved.getString("setup", null);
        if (setup != null) {
            try {
                apply(setup);
            } catch (Exception e) {
                saved.edit().remove("setup").commit();
            }
        }
        showReady();
    }

    private void showReady() {
        if (nfc == null) {
            show(RED, "No NFC", "This phone has no NFC, so it can't read cards.");
        } else if (!nfc.isEnabled()) {
            show(ORANGE, "NFC is off", "Switch on NFC in the phone's settings.");
        } else if (masterKey == null) {
            show(GREY, "Not set up", "Scan the setup QR shown by the Master, or tap a card to see its status.");
        } else if (grant() == null) {
            show(ORANGE, "Not joined yet", "Stay close to the Master and press \"Join the game\".");
        } else {
            show(GREY, "Tap a card", roleName() + ": hold a card against the back of the phone.");
        }
    }

    /** Reading usually takes a fraction of a second; showing it at once would only be a flash. */
    private void showReadingSoon() {
        status.postDelayed(showReading, 300);
    }

    private final Runnable showReading =
            () -> show(GREY, "Reading\u2026", "Hold the card still until the phone vibrates.");

    private void show(int color, String title, String text) {
        runOnUiThread(() -> {
            status.removeCallbacks(showReading);  // there is something newer to show
            status.setBackgroundColor(color);
            status.setText(title);
            details.setText(text);
            count.setText("Tokens collected: " + saved.getInt("count", 0)
                    + "\nStill to hand in: " + tokensToHandIn().size()
                    + "\nHanded in: " + saved.getInt("handed", 0));
            handInButton.setText(server != null ? "Stop"
                    : masterKey != null && grant() == null ? "Join the game" : "Hand in tokens");
        });
    }

    /** Use a setup QR. Changes nothing if it is not valid. */
    private void apply(String text) throws Exception {
        JSONObject setup = new JSONObject(text);
        if (setup.getInt("ctfdemo") != 5) {
            throw new IllegalArgumentException("unknown setup version");
        }
        int newRole = setup.getInt("role");
        byte[] key = Ntag424.hex(setup.getString("mk")), code = Ntag424.hex(setup.getString("inv"));
        Capture.decodeKey(key);
        if ((newRole != Exchange.HUNTER && newRole != Exchange.COLLECTOR) || code.length != 16) {
            throw new IllegalArgumentException("unknown role or invite");
        }
        byte[] pub = Ntag424.hex(setup.getString("pub"));
        Capture.decodeKey(pub);
        teamKey = pub;
        team = setup.getInt("team");
        masterKey = key;
        invite = code;
        role = newRole;
        openCards(saved.getString("tokenFileKey", null));
    }

    /** Taking tokens is possible only with the key that the Master sends when this phone joins. */
    private void openCards(String key) throws GeneralSecurityException {
        capture = key == null ? null : new Capture(Ntag424.hex(key), teamKey, team);
    }

    private String roleName() {
        return role == Exchange.HUNTER ? "Hunter" : "Collector";
    }

    private byte[] grant() {
        String text = saved.getString("grant", null);
        return text == null ? null : Ntag424.hex(text);
    }

    private List<byte[]> tokensToHandIn() {
        List<byte[]> tokens = new ArrayList<>();
        for (Map.Entry<String, ?> entry : saved.getAll().entrySet()) {
            if (entry.getKey().startsWith("token-") && tokens.size() < Exchange.MAX_TOKENS) {
                tokens.add(Ntag424.hex((String) entry.getValue()));
            }
        }
        return tokens;
    }

    /** Join the game if this phone has no grant yet, and otherwise hand in the tokens. */
    private void talkToMaster() {
        if (masterKey == null) {
            show(ORANGE, "Not set up", "Scan the setup QR shown by the Master first.");
            return;
        }
        List<byte[]> tokens = tokensToHandIn();
        byte[] grant = grant();
        if (grant != null && tokens.isEmpty()) {
            show(GREY, "Nothing to hand in", "Tap a card with a token first.");
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 && (checkSelfPermission("android.permission.BLUETOOTH_ADVERTISE")
                != PackageManager.PERMISSION_GRANTED || checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                != PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_ADVERTISE",
                    "android.permission.BLUETOOTH_CONNECT"}, ASK_BLUETOOTH);
            return;
        }
        BluetoothManager bluetooth = getSystemService(BluetoothManager.class);
        if (bluetooth == null || bluetooth.getAdapter() == null || !bluetooth.getAdapter().isEnabled()) {
            show(ORANGE, "Bluetooth is off", "Switch on Bluetooth and try again.");
            return;
        }
        stopTalking();
        try {
            Identity phone = new KeystoreIdentity();
            byte[] content = grant == null ? Exchange.joinRequest(invite, phone.publicKey())
                    : Exchange.handIn(grant, tokens);
            MessageServer started = new MessageServer(new Exchange(masterKey, content, phone),
                    grant == null ? new JoinListener(phone.publicKey()) : new HandInListener(tokens));
            server = started;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            show(ORANGE, grant == null ? "Joining\u2026" : "Handing in\u2026", grant == null
                    ? "Stay close to the Master and leave the QR on its screen."
                    : "Click \"Receive tokens\" on the Master and stay close to it.");
            started.start(this);
            status.postDelayed(timeout, MessageServer.OFFER_MS);
        } catch (Exception e) {
            stopTalking();
            show(RED, "Error", String.valueOf(e.getMessage()));
        }
    }

    private final Runnable timeout = this::giveUp;

    private void giveUp() {
        MessageServer current = server;
        if (current != null && current.busy()) {
            status.postDelayed(timeout, 1000);  // not in the middle of an exchange
            return;
        }
        stopTalking();
        show(ORANGE, "No answer", "The Master did not answer. Nothing is lost, so try again.");
    }

    private static String refusalText(int reason) {
        switch (reason) {
            case Exchange.NOT_READABLE:
                return "This Master can't read messages from this phone. Is it the Master whose QR you scanned?";
            case Exchange.NO_GRANT:
                return "The Master doesn't accept this phone's role. Ask for a new QR and join again.";
            case Exchange.NOT_SIGNED:
                return "The Master could not confirm that the message is from this phone. Ask for a new QR.";
            case Exchange.MASTER_PROBLEM:
                return "The Master had a problem. Try again in a moment.";
            default:
                return "The Master did not understand this app. Are both up to date?";
        }
    }

    private void stopTalking() {
        status.removeCallbacks(timeout);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (server != null) {
            server.stop();
            server = null;
        }
    }

    private abstract class TalkListener implements MessageServer.Listener {
        /** The answer to our message, if it was not refused as a whole. */
        abstract void answered(byte[] answer) throws GeneralSecurityException;

        @Override
        public void finished(byte[] answer) throws GeneralSecurityException {
            int reason = Exchange.refusal(answer);
            if (reason == 0) {
                answered(answer);
            } else {
                finish(RED, "Refused", refusalText(reason) + "\nNothing is lost.");
            }
        }

        @Override
        public void notReadable(int reason) {
            show(ORANGE, "Not understood", refusalText(reason) + "\nStill waiting for the right Master.");
        }

        @Override
        public void connected() {
            show(ORANGE, "Connected\u2026", "Stay close to the Master.");
        }

        /** A little later, so that the Master still gets our reply before Bluetooth closes. */
        void finish(int color, String title, String text) {
            runOnUiThread(() -> status.postDelayed(() -> {
                stopTalking();
                show(color, title, text);
            }, MessageServer.CLOSE_MS));
        }

        @Override
        public void failed(String reason) {
            runOnUiThread(() -> {
                stopTalking();
                show(RED, "Bluetooth problem", reason + "\nNothing is lost, so try again.");
            });
        }
    }

    private final class JoinListener extends TalkListener {
        private final byte[] phoneKey;

        JoinListener(byte[] phoneKey) {
            this.phoneKey = phoneKey;
        }

        @Override
        void answered(byte[] answer) throws GeneralSecurityException {
            Exchange.Joined joined = Exchange.readJoined(answer, phoneKey, role);
            if (joined == null) {
                finish(RED, "Not accepted", "This QR was already used, or a newer one has replaced it. "
                        + "Ask for a new QR.");
                return;
            }
            String key = Ntag424.hex(joined.tokenFileKey);
            if (!saved.edit().putString("grant", Ntag424.hex(joined.grant)).putString("tokenFileKey", key).commit()) {
                throw new IllegalStateException("could not save the grant");  // the Master will retry
            }
            openCards(key);
            finish(GREEN, "You are a " + roleName().toLowerCase(java.util.Locale.ROOT),
                    "Hold a card against the back of the phone to take its token.");
        }
    }

    private final class HandInListener extends TalkListener {
        private final List<byte[]> tokens;

        HandInListener(List<byte[]> tokens) {
            this.tokens = tokens;
        }

        @Override
        void answered(byte[] answer) throws GeneralSecurityException {
            Map<String, Integer> results = Exchange.readReceipt(answer, tokens);
            int counted = 0, already = 0, refused = 0;
            SharedPreferences.Editor edit = saved.edit();
            for (Map.Entry<String, Integer> result : results.entrySet()) {
                edit.remove("token-" + result.getKey());
                switch (result.getValue()) {
                    case Exchange.COUNTED: counted++; break;
                    case Exchange.ALREADY_COUNTED: already++; break;
                    default: refused++;
                }
            }
            edit.putInt("handed", saved.getInt("handed", 0) + counted);
            if (!edit.commit()) {
                throw new IllegalStateException("could not save the receipt");  // the Master will retry
            }
            finish(already + refused > 0 ? ORANGE : GREEN, "Tokens handed in",
                    counted + " counted by the Master"
                            + (already > 0 ? "\n" + already + " already counted earlier" : "")
                            + (refused > 0 ? "\n" + refused + " refused" : ""));
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != ASK_BLUETOOTH || results.length == 0) {
            return;
        }
        for (int result : results) {
            if (result != PackageManager.PERMISSION_GRANTED) {
                show(ORANGE, "No permission", "Talking to the Master needs the permission for nearby devices.");
                return;
            }
        }
        talkToMaster();
    }

    @Override
    protected void onDestroy() {
        stopTalking();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        IntentResult scan = IntentIntegrator.parseActivityResult(request, result, data);
        if (scan == null) {
            super.onActivityResult(request, result, data);
            return;
        }
        String text = scan.getContents();
        if (text == null) {
            return;  // cancelled
        }
        try {
            apply(text);
            String master = new JSONObject(text).getString("pub");
            SharedPreferences.Editor edit = saved.edit();
            if (!master.equals(saved.getString("master", master))) {
                edit.clear();  // another Master numbers its tokens from 1 again
            }
            // The old grant may be for another role. Tokens that were not handed in yet are kept.
            edit.putString("setup", text).putString("master", master).remove("grant")
                    .remove("tokenFileKey").commit();
            capture = null;  // until this phone has joined again
            talkToMaster();
        } catch (Exception e) {
            show(RED, "Wrong QR", "This is not a setup QR from the demo Master.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        reading = true;
        if (nfc == null) {
            return;
        }
        if (!nfc.isEnabled()) {
            showReady();
        }
        startReading();
        // Some phones block NFC for a moment after the camera was used and then ignore the request
        // above without telling us, so ask once more.
        status.postDelayed(startReading, 1000);
        // Safety net: without this, a card tapped while reading is off opens Android's own tag screen.
        // Now it comes back to this app, which pauses and resumes it and so starts reading again.
        comeBack = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
        nfc.enableForegroundDispatch(this, comeBack, null, null);
    }

    private PendingIntent comeBack;

    private final Runnable startReading = this::startReading;

    private void startReading() {
        nfc.enableReaderMode(this, this,
                NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
                        // Android's beep comes when a card is noticed, and players then take it away
                        // too early. The app vibrates when it is done instead.
                        | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS, null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        reading = false;
        status.removeCallbacks(startReading);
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
        Capture current = capture;
        if (server != null) {
            return;  // busy with the Master; the card stays as it is
        }
        String uid = Ntag424.hex(tag.getId());
        boolean finished;
        if (!checkNext && guard.stillThere(uid, SystemClock.elapsedRealtime())) {
            Log.i(TAG, "card is still there, ignored");
            finished = true;
        } else if (checkNext || current == null || grant() == null) {
            finished = checkCard(tag);
            Log.i(TAG, "checked, finished: " + finished);
        } else {
            finished = takeToken(tag, current);
            Log.i(TAG, "normal tap, finished: " + finished);
        }
        if (finished) {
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
                CardStatus status = found.card.status();  // reads only; fails when the card is gone
                if (checkNext) {  // the button was pressed while the card was still there
                    Log.i(TAG, "checked a card that was still there");
                    showChecked(status, null);
                }
                guard.seen(uid, SystemClock.elapsedRealtime());
                Thread.sleep(200);
            }
        } catch (IOException | SecurityException e) {
            // Gone, or lost for a moment: the guard tells the difference when it is found again.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            found.close();
        }
    }

    /** Returns false if the player should simply tap the card again. */
    private boolean takeToken(Tag tag, Capture current) {
        Connection found = Connection.to(tag);
        if (found == null) {
            vibrate(false);
            show(RED, "Wrong card", unsuitable(tag));
            return true;
        }
        showReadingSoon();
        SavedStore store = new SavedStore();
        StringBuilder log = new StringBuilder();
        long start = System.nanoTime();
        try {
            found.radio.connect();
            String token = current.run(found.card, tag.getId(), store,
                    text -> log.append("✓ ").append(text).append('\n'));
            long ms = (System.nanoTime() - start) / 1_000_000;
            vibrate(true);
            show(GREEN, "Token captured", log + "\n" + token + "\n\nTime: " + ms + " ms");
        } catch (Capture.Refused e) {
            vibrate(false);
            if (e.emptyCard) {
                show(GREY, "Empty card", "There is no token on this card.");
            } else {
                show(RED, "Refused", log + "\n" + e.getMessage());
            }
        } catch (IOException | SecurityException e) {
            // Android throws a SecurityException when the card was swapped or tapped again.
            vibrate(false);
            if (store.pending(Ntag424.hex(tag.getId())) != null) {
                show(RED, "Tap this card again!", "The token is only half taken. Hold the SAME card against "
                        + "the phone until it vibrates.");
            } else {
                show(ORANGE, "Card moved too early", "Nothing was taken. Hold the card still until the phone "
                        + "vibrates.");
            }
            return false;
        } catch (Exception e) {
            vibrate(false);
            show(RED, "Error", log + "\n" + e.getMessage());
        } finally {
            found.close();
        }
        return true;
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
                return new Connection(iso, new Ntag424Card(apdu -> {
                    iso.setTimeout(2000);
                    return iso.transceive(apdu);
                }));
            }
            NfcA simple = NfcA.get(tag);
            // MIFARE Classic cards give another number here; they don't know the commands of an NTAG.
            if (simple != null && simple.getSak() == 0) {
                return new Connection(simple, new Ntag21xCard(simple::transceive));
            }
            return null;
        }

        void close() {
            try {
                radio.close();
            } catch (IOException | SecurityException ignored) {
                // The card is already gone.
            }
        }
    }

    /** What a phone can do without joining: read the public status. Never changes the card. */
    private boolean checkCard(Tag tag) {
        Connection found = Connection.to(tag);
        CardStatus card = null;
        if (found != null) {
            showReadingSoon();
            try {
                found.radio.connect();
                card = found.card.status();
            } catch (IOException | SecurityException e) {
                vibrate(false);
                show(ORANGE, "Card moved too early", "Hold the card still until the phone vibrates.");
                return false;
            } finally {
                found.close();
            }
        }
        showChecked(card, found == null ? unsuitable(tag) : null);
        return true;
    }

    /** What to tell about a kind of card that the game can't use. */
    private static String unsuitable(Tag tag) {
        NfcA simple = NfcA.get(tag);
        boolean classic = simple != null && (simple.getSak() & 0x08) != 0;
        return (classic ? "This is a MIFARE Classic card." : "This kind of card can't be used.")
                + " The game uses NTAG424 DNA, or NTAG213, 215 and 216.";
    }

    private void showChecked(CardStatus card, String unknown) {
        checkNext = false;  // only now: if the card moved too early, the next tap is still a check
        buzz(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE));
        if (card == null || !card.gameCard) {
            show(RED, "Not a game card", unknown != null ? unknown : "This card was not prepared for the game.");
        } else {
            show(card.value == CardStatus.CARRIES ? GREEN : GREY, card.describe(),
                    "Checked. Nothing was taken from this card.");
        }
    }

    /** One long buzz when a token was taken, two short ones when it wasn't. A check gives one short buzz. */
    private void vibrate(boolean captured) {
        buzz(captured ? VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE)
                : VibrationEffect.createWaveform(new long[]{0, 80, 100, 80}, -1));
    }

    private void buzz(VibrationEffect effect) {
        Vibrator vibrator = getSystemService(Vibrator.class);
        if (vibrator != null) {
            vibrator.vibrate(effect);
        }
    }

    /** commit() instead of apply(): the data must be on disk before the card is changed. */
    private final class SavedStore implements Capture.Store {
        @Override
        public byte[] pending(String uid) {
            String text = saved.getString("pending-" + uid, null);
            return text == null ? null : Ntag424.hex(text);
        }

        @Override
        public void dropPending(String uid) {
            check(saved.edit().remove("pending-" + uid).commit());
        }

        @Override
        public void setPending(String uid, byte[] token) {
            check(saved.edit().putString("pending-" + uid, Ntag424.hex(token)).commit());
        }

        @Override
        public boolean isCollected(String serial) {
            return saved.getBoolean("collected-" + serial, false);
        }

        @Override
        public void collect(String serial, String uid, byte[] token) {
            int total = saved.getInt("count", 0) + (isCollected(serial) ? 0 : 1);
            check(saved.edit().putBoolean("collected-" + serial, true).putInt("count", total)
                    .putString("token-" + serial, Ntag424.hex(token)).remove("pending-" + uid).commit());
        }

        private void check(boolean stored) {
            if (!stored) {
                throw new IllegalStateException("The phone could not save the token");
            }
        }
    }
}
