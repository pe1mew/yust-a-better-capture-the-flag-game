package nl.pe1mew.ctftrial;

import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;

import java.util.HashMap;
import java.util.Map;

/**
 * Tries two parts of the draft protocol: a join code from phone to phone, and Bluetooth with the receiver announcing.
 * Can be started by a computer: --es mode receive|send|choose|again|forget|show|scan [--ei runs 5] [--ez list true] [--ez service true]
 */
public class TrialActivity extends Activity {
    private static final int CAMERA = 1, BLUETOOTH = 2;
    private static final long REFRESH = 30_000;

    private TextView text;
    private FrameLayout stage;
    private DecoratedBarcodeView camera;
    private Receiver receiver;
    private Sender sender;
    private Chooser chooser;
    private BluetoothDevice chosen;
    private Runnable afterPermission;
    private boolean dim;
    private int scanned;
    private long scanStarted;
    private String lastCode;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout first = new LinearLayout(this), second = new LinearLayout(this);
        button(first, "Show code", this::showCode);
        button(first, "Scan code", this::scanCode);
        button(first, "Dim", () -> brightness(!dim));
        button(second, "Receive", this::receive);
        button(second, "Send", () -> send(1));
        button(second, "Stop", this::stop);
        LinearLayout third = new LinearLayout(this);
        button(third, "Choose + send", () -> choose(false));
        button(third, "From a list", () -> choose(true));
        button(third, "Send again", () -> again(1));
        page.addView(first);
        page.addView(second);
        page.addView(third);
        stage = new FrameLayout(this);
        page.addView(stage);
        text = new TextView(this);
        text.setPadding(24, 24, 24, 24);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(text);
        page.addView(scroll);
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
            return insets;
        });
        page.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        setContentView(page);
        onNewIntent(getIntent());
    }

    private void button(LinearLayout row, String name, Runnable action) {
        Button button = new Button(this);
        button.setText(name);
        button.setOnClickListener(view -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String mode = intent.getStringExtra("mode");
        if (mode == null) {
            return;
        }
        switch (mode) {
            case "receive": receive(); break;
            case "send": send(intent.getIntExtra("runs", 1)); break;
            case "choose": choose(intent.getBooleanExtra("list", false)); break;
            case "again": again(intent.getIntExtra("runs", 1)); break;
            case "forget": chooser().forget(); break;
            case "show": showCode(); break;
            case "scan": scanCode(); break;
            default: stop();
        }
    }

    private void log(String line) {
        Log.i("ctftrial", line);
        runOnUiThread(() -> text.setText(line + "\n" + text.getText()));
    }

    private void stop() {
        stage.removeCallbacks(refresh);
        if (camera != null) {
            camera.pause();
            camera = null;
        }
        stage.removeAllViews();
        if (receiver != null) {
            receiver.stop();
            receiver = null;
        }
        if (sender != null) {
            sender.end();
            sender = null;
        }
    }

    @Override
    protected void onDestroy() {
        stop();
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (camera != null) {
            camera.pause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (camera != null) {
            camera.resume();
        }
    }

    private void brightness(boolean low) {
        dim = low;
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.screenBrightness = low ? 0.02f : 1f;
        getWindow().setAttributes(window);
        log(low ? "screen at 2%" : "screen at 100%");
    }

    // --- join code ---

    private void showCode() {
        stop();
        refresh.run();
    }

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            try {
                Map<EncodeHintType, Object> hints = new HashMap<>();
                hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.L);
                hints.put(EncodeHintType.MARGIN, 4);
                BitMatrix code = new QRCodeWriter().encode(Formats.code(System.currentTimeMillis() / 1000),
                        BarcodeFormat.QR_CODE, 0, 0, hints);
                int size = getResources().getDisplayMetrics().widthPixels, scale = size / code.getWidth();
                int[] pixels = new int[code.getWidth() * code.getHeight()];
                for (int i = 0; i < pixels.length; i++) {
                    pixels[i] = code.get(i % code.getWidth(), i / code.getWidth()) ? Color.BLACK : Color.WHITE;
                }
                Bitmap small = Bitmap.createBitmap(pixels, code.getWidth(), code.getHeight(), Bitmap.Config.ARGB_8888);
                ImageView view = new ImageView(TrialActivity.this);
                view.setImageBitmap(Bitmap.createScaledBitmap(small, scale * code.getWidth(), scale * code.getHeight(), false));
                stage.removeAllViews();
                stage.addView(view, new FrameLayout.LayoutParams(size, size));
                log("new code of " + (code.getWidth() - 8) + " modules");
            } catch (com.google.zxing.WriterException e) {
                log("FAIL: " + e.getMessage());
            }
            stage.postDelayed(this, REFRESH);
        }
    };

    private void scanCode() {
        if (!allowed(CAMERA, this::scanCode, "android.permission.CAMERA")) {
            return;
        }
        stop();
        camera = new DecoratedBarcodeView(this);
        camera.setStatusText("");
        int size = getResources().getDisplayMetrics().widthPixels;
        stage.addView(camera, new FrameLayout.LayoutParams(size, size));
        scanStarted = SystemClock.elapsedRealtime();
        scanned = 0;
        lastCode = null;
        camera.decodeContinuous(result -> {
            if (result.getText().equals(lastCode)) {
                return;
            }
            lastCode = result.getText();
            try {
                log("scan " + ++scanned + ": OK, " + Formats.age(lastCode, System.currentTimeMillis() / 1000)
                        + " s old by this clock, after " + (SystemClock.elapsedRealtime() - scanStarted) + " ms");
            } catch (IllegalArgumentException e) {
                log("scan: FAIL, " + e.getMessage());
            }
        });
        camera.resume();
        log("scanning");
    }

    // --- Bluetooth ---

    private void receive() {
        if (bluetoothAllowed(this::receive)) {
            stop();
            receiver = new Receiver(this::log);
            receiver.start(this);
        }
    }

    private void send(int runs) {
        if (bluetoothAllowed(() -> send(runs))) {
            stop();
            log("looking for a receiver");
            sender = new Sender(this, runs, null, this::log);
            sender.start();
        }
    }

    /** Google's way for apps for children: Android looks for the leader, and the player confirms. */
    private void choose(boolean list) {
        if (Build.VERSION.SDK_INT < 31 || allowed(BLUETOOTH, () -> choose(list), "android.permission.BLUETOOTH_CONNECT")) {
            stop();
            log("asking Android for a leader; may look for devices itself: " + (checkSelfPermission(Build.VERSION.SDK_INT >= 31
                    ? "android.permission.BLUETOOTH_SCAN" : "android.permission.ACCESS_FINE_LOCATION")
                    == PackageManager.PERMISSION_GRANTED));
            chooser().ask(!list, getIntent().getBooleanExtra("service", false));
        }
    }

    private Chooser chooser() {
        if (chooser == null) {
            chooser = new Chooser(this, this::log, device -> {
                chosen = device;
                again(1);
            });
        }
        return chooser;
    }

    /** To the leader that was chosen before, without Android's screen. */
    private void again(int runs) {
        if (chosen == null) {
            log("choose a leader first");
            return;
        }
        stop();
        sender = new Sender(this, runs, chosen, this::log);
        sender.start();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == Chooser.REQUEST) {
            chooser().answered(result, data);
        }
    }

    private boolean bluetoothAllowed(Runnable next) {
        return Build.VERSION.SDK_INT >= 31
                ? allowed(BLUETOOTH, next, "android.permission.BLUETOOTH_ADVERTISE", "android.permission.BLUETOOTH_CONNECT",
                        "android.permission.BLUETOOTH_SCAN")
                : allowed(BLUETOOTH, next, "android.permission.ACCESS_FINE_LOCATION");
    }

    private boolean allowed(int request, Runnable next, String... permissions) {
        for (String permission : permissions) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                afterPermission = next;
                requestPermissions(permissions, request);
                return false;
            }
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        for (int result : results) {
            if (result != PackageManager.PERMISSION_GRANTED) {
                log("FAIL: no permission");
                return;
            }
        }
        if (afterPermission != null && results.length > 0) {
            afterPermission.run();
        }
    }
}
