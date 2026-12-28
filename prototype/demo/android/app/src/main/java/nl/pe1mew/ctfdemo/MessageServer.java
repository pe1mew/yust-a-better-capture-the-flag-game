package nl.pe1mew.ctfdemo;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Log;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Offers one message over Bluetooth LE. The Master connects, reads the parts and writes the answer. */
@SuppressLint("MissingPermission")  // MainActivity asks for permission before it creates this
final class MessageServer {
    interface Listener {
        void connected();
        /** Must store the result before it returns: the Master is told right after. */
        void finished(byte[] answer) throws GeneralSecurityException;
        void failed(String reason);
        /** The other side says it can't read our message. Not proven, so keep waiting. */
        void notReadable(int reason);
    }

    // Waiting times, as agreed in PROTOCOL.md.
    /** How long to offer a message to the Master. */
    static final long OFFER_MS = 120_000;
    /** Close a connection on which nothing happens for this long. */
    static final long IDLE_MS = 15_000;
    /** Wait this long after confirming the last part, so that the confirmation still gets out. */
    static final long CLOSE_MS = 500;

    static final UUID SERVICE = UUID.fromString("7c9e0001-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID SELECT = UUID.fromString("7c9e0002-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID DATA = UUID.fromString("7c9e0003-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID ANSWER = UUID.fromString("7c9e0004-5a1d-4c3b-9f27-c7fde3000001");
    private static final String TAG = "ctfdemo";

    private static final class Session {
        int chunk;
        Exchange.Answer answer;
    }

    private final Exchange exchange;
    private final Listener listener;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private volatile boolean done;
    private final Handler clock = new Handler(Looper.getMainLooper());
    private volatile BluetoothDevice connected;
    private volatile long lastRequest;

    MessageServer(Exchange exchange, Listener listener) {
        this.exchange = exchange;
        this.listener = listener;
    }

    void start(Context context) {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        advertiser = manager.getAdapter().getBluetoothLeAdvertiser();
        server = manager.openGattServer(context, callback);
        if (advertiser == null || server == null) {
            fail("Bluetooth is not available");
            return;
        }
        BluetoothGattService service =
                new BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        service.addCharacteristic(new BluetoothGattCharacteristic(SELECT,
                BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
        service.addCharacteristic(new BluetoothGattCharacteristic(DATA,
                BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ));
        service.addCharacteristic(new BluetoothGattCharacteristic(ANSWER,
                BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
        server.addService(service);  // continues in onServiceAdded
    }

    /** True while the Master is busy with our message. */
    boolean busy() {
        return connected != null && SystemClock.elapsedRealtime() - lastRequest < IDLE_MS;
    }

    private final Runnable closeIdle = new Runnable() {
        @Override
        public void run() {
            BluetoothDevice device = connected;
            BluetoothGattServer current = server;
            if (device == null || current == null) {
                return;
            }
            if (busy()) {
                clock.postDelayed(this, 1000);
            } else {
                Log.i(TAG, "connection was idle, closing it");
                current.cancelConnection(device);
            }
        }
    };

    private void advertise() {
        BluetoothLeAdvertiser current = advertiser;
        if (current != null && !done) {
            current.stopAdvertising(advertising);  // some phones stop by themselves when connected, some don't
            current.startAdvertising(
                    new AdvertiseSettings.Builder()
                            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                            .setConnectable(true).build(),
                    new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(SERVICE)).build(),
                    advertising);
        }
    }

    /** Safe to call more than once. */
    void stop() {
        done = true;
        clock.removeCallbacksAndMessages(null);
        try {
            if (advertiser != null) {
                advertiser.stopAdvertising(advertising);
            }
            if (server != null) {
                server.close();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Bluetooth was already off", e);
        }
        advertiser = null;
        server = null;
    }

    private void fail(String reason) {
        if (!done) {
            done = true;
            listener.failed(reason);
        }
    }

    private final AdvertiseCallback advertising = new AdvertiseCallback() {
        @Override
        public void onStartFailure(int error) {
            if (error == ADVERTISE_FAILED_ALREADY_STARTED) {
                return;
            }
            fail("The phone could not announce itself (Bluetooth error " + error + ")");
        }
    };

    private final BluetoothGattServerCallback callback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            if (status != BluetoothGatt.GATT_SUCCESS || advertiser == null) {
                fail("The phone could not start Bluetooth");
                return;
            }
            advertise();
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int state) {
            Log.i(TAG, "connection state " + state + ", status " + status);
            sessions.remove(device.getAddress());  // every connection starts from the beginning
            if (state != BluetoothProfile.STATE_CONNECTED && device.equals(connected)) {
                connected = null;
                clock.removeCallbacks(closeIdle);
                clock.post(MessageServer.this::advertise);  // offer the message again
            }
        }

        /** Android reports every Bluetooth connection of the phone here; this one really is about us. */
        private void touched(BluetoothDevice device) {
            lastRequest = SystemClock.elapsedRealtime();
            if (!device.equals(connected)) {
                connected = device;
                clock.removeCallbacks(closeIdle);
                clock.postDelayed(closeIdle, 1000);
            }
        }

        private Session session(BluetoothDevice device) {
            return sessions.computeIfAbsent(device.getAddress(), address -> {
                Session session = new Session();
                session.answer = exchange.new Answer();
                return session;
            });
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int id,
                BluetoothGattCharacteristic characteristic, boolean prepared, boolean answer, int offset,
                byte[] value) {
            touched(device);
            int status = BluetoothGatt.GATT_SUCCESS;
            byte[] result = null;
            if (prepared || offset != 0) {
                status = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
            } else if (SELECT.equals(characteristic.getUuid()) && value.length == 2) {
                session(device).chunk = (value[0] & 0xFF) << 8 | (value[1] & 0xFF);
                if (session(device).chunk == 0) {
                    listener.connected();
                }
            } else if (ANSWER.equals(characteristic.getUuid()) && !done && Exchange.plainRefusal(value) != 0) {
                listener.notReadable(Exchange.plainRefusal(value));
            } else if (ANSWER.equals(characteristic.getUuid()) && !done) {
                try {
                    result = session(device).answer.add(value);
                    if (result != null) {
                        listener.finished(result);
                        done = true;  // only now: if saving failed, the Master may try again
                    }
                } catch (GeneralSecurityException | RuntimeException e) {
                    Log.w(TAG, "answer refused", e);
                    status = BluetoothGatt.GATT_FAILURE;
                }
            } else {
                status = BluetoothGatt.GATT_FAILURE;
            }
            BluetoothGattServer current = server;
            if (answer && current != null) {
                current.sendResponse(device, id, status, 0, null);
            }
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int id, int offset,
                BluetoothGattCharacteristic characteristic) {
            BluetoothGattServer current = server;
            if (current == null) {
                return;
            }
            touched(device);
            byte[] value = DATA.equals(characteristic.getUuid())
                    ? exchange.chunk(session(device).chunk) : new byte[0];
            // Long values are read in several requests, each with a higher offset.
            if (offset > value.length) {
                current.sendResponse(device, id, BluetoothGatt.GATT_INVALID_OFFSET, offset, null);
            } else {
                current.sendResponse(device, id, BluetoothGatt.GATT_SUCCESS, offset,
                        Arrays.copyOfRange(value, offset, value.length));
            }
        }
    };
}
