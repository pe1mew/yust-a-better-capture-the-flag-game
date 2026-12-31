package nl.pe1mew.ctfnext;

import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanResult;
import android.companion.AssociationRequest;
import android.companion.BluetoothLeDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.util.Log;

import java.nio.ByteOrder;
import java.util.function.Consumer;

/**
 * Lets Android itself look for the phone or computer that receives, and the player confirm it on a screen of Android (D7). So this app doesn't look for
 * devices, and needs no permission for that. The player confirms at each hand-in, because a phone changes its address.
 */
@SuppressWarnings("deprecation")  // the newer way does not exist before Android 13, and this one still works there
final class Chooser {
    static final int REQUEST = 7;
    /** Android 10 stops looking after 20 seconds, and doesn't tell the app. */
    private static final long LOOK_MS = 21_000;
    /** What phones announce before our UUID: nothing, the flags of an Android phone, or also the power of an iPhone. */
    private static final int[] BEFORE = {0, 3, 6};
    /** CompanionDeviceManager.RESULT_DISCOVERY_TIMEOUT, which older versions don't have. */
    private static final int TIMED_OUT = 2;
    private static final String TAG = "ctfnext";

    enum Failure {NOT_POSSIBLE, NOT_FOUND, CANCELLED}

    private final Activity activity;
    private final Consumer<BluetoothDevice> chosen;
    private final Consumer<Failure> failed;
    private final Handler clock = new Handler(Looper.getMainLooper());
    /** shown: Android's screen was started, so the answer comes in answered(). */
    private boolean looking, shown;

    Chooser(Activity activity, Consumer<BluetoothDevice> chosen, Consumer<Failure> failed) {
        this.activity = activity;
        this.chosen = chosen;
        this.failed = failed;
    }

    boolean looking() {
        return looking;
    }

    /** team: 0 for the Game Master. kinds: of Announcement; one of them is enough. */
    void ask(String gameId, int team, int... kinds) {
        CompanionDeviceManager manager = activity.getSystemService(CompanionDeviceManager.class);
        if (manager == null || !activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)) {
            failed.accept(Failure.NOT_POSSIBLE);
            return;
        }
        AssociationRequest.Builder request = new AssociationRequest.Builder().setSingleDevice(true);
        for (int before : BEFORE) {
            for (int kind : kinds) {
                byte[][] filter = Announcement.filter(kind, team, gameId, before);
                BluetoothLeDeviceFilter.Builder one = new BluetoothLeDeviceFilter.Builder().setRawDataFilter(filter[0], filter[1]);
                // Named after the team or the game, because otherwise Android shows only an address. A name has at most 10 characters of ours.
                request.addDeviceFilter((team == 0 ? one.setRenameFromBytes("CTF game ", "", Announcement.gameAt(before), 4, ByteOrder.LITTLE_ENDIAN)
                        : one.setRenameFromBytes("CTF team ", "", Announcement.teamAt(before), 1, ByteOrder.BIG_ENDIAN)).build());
            }
        }
        looking = true;
        shown = false;
        clock.postDelayed(nothing, LOOK_MS);
        manager.associate(request.build(), new CompanionDeviceManager.Callback() {
            @Override
            public void onDeviceFound(IntentSender screen) {
                if (!looking) {
                    return;
                }
                clock.removeCallbacks(nothing);
                shown = true;
                try {
                    activity.startIntentSenderForResult(screen, REQUEST, null, 0, 0, 0);
                } catch (IntentSender.SendIntentException e) {
                    Log.e(TAG, "Android's screen", e);
                    end(Failure.NOT_POSSIBLE);
                }
            }

            @Override
            public void onFailure(CharSequence error) {
                Log.i(TAG, "Android found nothing: " + error);
                if (!shown) {  // since Android 13 this also comes when the player presses Cancel
                    end(Failure.NOT_FOUND);
                }
            }
        }, null);
    }

    private final Runnable nothing = () -> end(Failure.NOT_FOUND);

    private void end(Failure why) {
        if (looking) {
            looking = false;
            clock.removeCallbacks(nothing);
            failed.accept(why);
        }
    }

    /** What the player did on Android's screen. */
    void answered(int result, Intent data) {
        if (result != Activity.RESULT_OK || data == null) {
            end(result == TIMED_OUT ? Failure.NOT_FOUND : Failure.CANCELLED);
            return;
        }
        Parcelable found = data.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE);
        BluetoothDevice device = found instanceof ScanResult ? ((ScanResult) found).getDevice()
                : found instanceof BluetoothDevice ? (BluetoothDevice) found : null;
        if (device == null) {
            Log.e(TAG, "Android gave no phone, but " + (found == null ? data.getExtras() == null ? "nothing" : data.getExtras().keySet() : found.getClass()));
            end(Failure.NOT_POSSIBLE);
            return;
        }
        looking = false;
        clock.removeCallbacks(nothing);
        chosen.accept(device);
    }

    /** Our own screen is back. If Android's screen never came, there was no answer and there won't be one. */
    void resumed() {
        if (shown) {
            end(Failure.CANCELLED);
        }
    }

    /** Stop waiting: the screen is gone. */
    void stop() {
        looking = false;
        clock.removeCallbacks(nothing);
    }

    /** Android remembers every phone that was chosen, also after its address has changed. */
    void forget() {
        try {
            CompanionDeviceManager manager = activity.getSystemService(CompanionDeviceManager.class);
            for (String address : manager.getAssociations()) {
                manager.disassociate(address);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "forgetting the choice", e);
        }
    }
}
