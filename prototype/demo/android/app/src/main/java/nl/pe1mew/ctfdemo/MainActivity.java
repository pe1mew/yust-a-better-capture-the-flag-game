package nl.pe1mew.ctfdemo;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

import org.json.JSONObject;

import java.io.IOException;

/** One screen: scan the Master's setup QR, then tap cards to take their token. */
public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {
    private static final int GREEN = Color.rgb(27, 120, 55), RED = Color.rgb(180, 40, 30),
            ORANGE = Color.rgb(170, 95, 0), GREY = Color.rgb(80, 80, 80);

    private TextView status, details, count;
    private SharedPreferences saved;
    private NfcAdapter nfc;
    private volatile Capture capture;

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
        page.addView(scan);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        // Recent Android versions draw apps behind the status bar unless they make room for it.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);

        String setup = saved.getString("setup", null);
        if (setup != null) {
            try {
                capture = parse(setup);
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
        } else if (capture == null) {
            show(GREY, "Not set up", "Scan the setup QR shown by the Master.");
        } else {
            show(GREY, "Tap a card", "Hold the card against the back of the phone.");
        }
    }

    private void show(int color, String title, String text) {
        runOnUiThread(() -> {
            status.setBackgroundColor(color);
            status.setText(title);
            details.setText(text);
            count.setText("Tokens collected: " + saved.getInt("count", 0));
        });
    }

    private static Capture parse(String text) throws Exception {
        JSONObject setup = new JSONObject(text);
        if (setup.getInt("ctfdemo") != 1) {
            throw new IllegalArgumentException("unknown setup version");
        }
        return new Capture(Ntag424.hex(setup.getString("cmk")), Ntag424.hex(setup.getString("pub")),
                setup.getInt("team"));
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
            Capture scanned = parse(text);
            if (!text.equals(saved.getString("setup", null))) {
                // Another Master numbers its tokens from 1 again, so start with a clean list.
                saved.edit().clear().putString("setup", text).commit();
            }
            capture = scanned;
            showReady();
        } catch (Exception e) {
            show(RED, "Wrong QR", "This is not a setup QR from the demo Master.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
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
        nfc.enableForegroundDispatch(this, PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)),
                null, null);
    }

    private final Runnable startReading = this::startReading;

    private void startReading() {
        nfc.enableReaderMode(this, this,
                NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        status.removeCallbacks(startReading);
        if (nfc != null) {
            nfc.disableForegroundDispatch(this);
            nfc.disableReaderMode(this);
        }
    }

    /** Called on a background thread for every card. */
    @Override
    public void onTagDiscovered(Tag tag) {
        Capture current = capture;
        if (current == null) {
            showReady();
            return;
        }
        IsoDep iso = IsoDep.get(tag);
        if (iso == null) {
            show(RED, "Wrong card", "This is not an NTAG424 game card.");
            return;
        }
        StringBuilder log = new StringBuilder();
        long start = System.nanoTime();
        try {
            iso.connect();
            iso.setTimeout(2000);
            String token = current.run(iso::transceive, tag.getId(), new SavedStore(),
                    text -> log.append("✓ ").append(text).append('\n'));
            long ms = (System.nanoTime() - start) / 1_000_000;
            show(GREEN, "Token captured", log + "\n" + token + "\n\nTime: " + ms + " ms");
        } catch (Capture.Refused e) {
            show(RED, "Refused", log + "\n" + e.getMessage());
        } catch (IOException | SecurityException e) {
            // Android throws a SecurityException when the card was swapped or tapped again.
            show(ORANGE, "Tap again", log + "\nThe connection broke. Hold the same card still.");
        } catch (Exception e) {
            show(RED, "Error", log + "\n" + e.getMessage());
        } finally {
            try {
                iso.close();
            } catch (IOException | SecurityException ignored) {
                // The card is already gone.
            }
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
        public void setPending(String uid, byte[] token) {
            check(saved.edit().putString("pending-" + uid, Ntag424.hex(token)).commit());
        }

        @Override
        public boolean isCollected(String serial) {
            return saved.getBoolean("collected-" + serial, false);
        }

        @Override
        public void collect(String serial, String uid) {
            int total = saved.getInt("count", 0) + (isCollected(serial) ? 0 : 1);
            check(saved.edit().putBoolean("collected-" + serial, true).putInt("count", total)
                    .remove("pending-" + uid).commit());
        }

        private void check(boolean stored) {
            if (!stored) {
                throw new IllegalStateException("The phone could not save the token");
            }
        }
    }
}
