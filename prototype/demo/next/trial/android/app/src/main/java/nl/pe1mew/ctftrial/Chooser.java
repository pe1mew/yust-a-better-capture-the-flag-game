package nl.pe1mew.ctftrial;

import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.companion.AssociationRequest;
import android.companion.BluetoothLeDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.function.Consumer;

/**
 * Lets Android itself look for the leader, and the player confirm it on a screen of Android (Companion Device Manager). Google asks this
 * of apps for children. This app then doesn't look for devices itself, so it doesn't need the permission for that.
 */
@SuppressWarnings("deprecation")  // the newer way does not exist before Android 13, and this one still works there
final class Chooser {
    static final int REQUEST = 7;

    private final Activity activity;
    private final Consumer<String> log;
    private final Consumer<BluetoothDevice> chosen;
    private final Handler clock = new Handler(Looper.getMainLooper());
    /** Android 10 stops looking after 20 seconds, and then doesn't tell the app. */
    private final Runnable nothing;
    private long asked, shown;

    Chooser(Activity activity, Consumer<String> log, Consumer<BluetoothDevice> chosen) {
        this.activity = activity;
        this.log = log;
        this.chosen = chosen;
        nothing = () -> log.accept("FAIL: no leader found in 21 seconds, and Android said nothing");
    }

    /** single: Android shows the first leader that fits, and only asks yes or no. Otherwise it shows a list. byService: see bytes(). */
    void ask(boolean single, boolean byService) {
        CompanionDeviceManager manager = activity.getSystemService(CompanionDeviceManager.class);
        if (manager == null || !activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)) {
            log.accept("FAIL: this phone doesn't have Android's screen for this");
            return;
        }
        AssociationRequest.Builder request = new AssociationRequest.Builder().setSingleDevice(single);
        if (byService) {
            // Everything of the announcement except the score, as in Sender.
            ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(Formats.ANNOUNCED),
                    ParcelUuid.fromString("ffffffff-ffff-ffff-ffff-ffffffff0000")).build();
            request.addDeviceFilter(new BluetoothLeDeviceFilter.Builder().setScanFilter(filter).build());
        } else {
            request.addDeviceFilter(bytes(3)).addDeviceFilter(bytes(6));  // an Android phone, and an iPhone
        }
        asked = SystemClock.elapsedRealtime();
        clock.removeCallbacks(nothing);
        clock.postDelayed(nothing, 21_000);
        manager.associate(request.build(),
                new CompanionDeviceManager.Callback() {
                    @Override
                    public void onDeviceFound(IntentSender screen) {
                        clock.removeCallbacks(nothing);
                        shown = SystemClock.elapsedRealtime();
                        log.accept("Android's screen is ready after " + (shown - asked) + " ms");
                        try {
                            activity.startIntentSenderForResult(screen, REQUEST, null, 0, 0, 0);
                        } catch (IntentSender.SendIntentException e) {
                            log.accept("FAIL: could not show Android's screen, " + e.getMessage());
                        }
                    }

                    @Override
                    public void onFailure(CharSequence error) {
                        clock.removeCallbacks(nothing);
                        log.accept("FAIL: Android found no leader, " + error + ", after "
                                + (SystemClock.elapsedRealtime() - asked) + " ms");
                    }
                }, null);
    }

    /**
     * The same filter as raw bytes. On Android 10 the filter on a service never matches: the phone finds the leader, but the screen
     * doesn't come. start: how much the phone announces before our service. Named after the team, because otherwise Android shows only
     * an address.
     */
    private static BluetoothLeDeviceFilter bytes(int start) {
        byte[] value = new byte[62], mask = new byte[62];  // Android wants the size of a whole announcement
        value[start] = 17;  // length
        value[start + 1] = 7;  // a list of services of 16 bytes
        mask[start] = mask[start + 1] = -1;
        ByteBuffer service = ByteBuffer.allocate(16).putLong(Formats.ANNOUNCED.getMostSignificantBits())
                .putLong(Formats.ANNOUNCED.getLeastSignificantBits());
        for (int i = 2; i < 16; i++) {  // backwards in the announcement, and without the score
            value[start + 2 + i] = service.get(15 - i);
            mask[start + 2 + i] = -1;
        }
        return new BluetoothLeDeviceFilter.Builder().setRawDataFilter(value, mask)
                .setRenameFromBytes("CTF team ", "", start + 8, 1, ByteOrder.BIG_ENDIAN).build();
    }

    void answered(int result, Intent data) {
        ScanResult found = result == Activity.RESULT_OK && data != null
                ? data.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE) : null;
        if (found == null) {
            log.accept("nothing chosen, answer " + result);
            return;
        }
        log.accept("chosen, " + (SystemClock.elapsedRealtime() - shown) + " ms after the screen; " + remembered().size() + " remembered");
        chosen.accept(found.getDevice());
    }

    private List<String> remembered() {
        return activity.getSystemService(CompanionDeviceManager.class).getAssociations();
    }

    /** Android remembers every phone that was chosen. A leader's address changes, so that is of no use afterwards. */
    void forget() {
        for (String address : remembered()) {
            activity.getSystemService(CompanionDeviceManager.class).disassociate(address);
        }
        log.accept("forgotten, " + remembered().size() + " remembered");
    }
}
