package nl.pe1mew.ctfnext;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertisingSet;
import android.bluetooth.le.AdvertisingSetCallback;
import android.bluetooth.le.AdvertisingSetParameters;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Log;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;

/** Announces a phone that receives, and passes what others send to a Receiver. Start, stop and score are for the main thread. */
@SuppressLint("MissingPermission")  // the screen asks for permission before it makes this
final class BluetoothReceiver {
    static final UUID SERVICE = UUID.fromString("7c9e0011-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID MESSAGE = UUID.fromString("7c9e0012-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID SELECT = UUID.fromString("7c9e0013-5a1d-4c3b-9f27-c7fde3000001");
    static final UUID ANSWER = UUID.fromString("7c9e0014-5a1d-4c3b-9f27-c7fde3000001");
    private static final String TAG = "ctfnext";
    private static final long CHECK_MS = 5_000, START_MS = 10_000;

    private static final class Phone {
        final BluetoothDevice device;
        final Receiver.Connection connection;

        Phone(BluetoothDevice device, Receiver.Connection connection) {
            this.device = device;
            this.connection = connection;
        }
    }

    private final Receiver receiver;
    private final IntFunction<UUID> announcement;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Phone> phones = new ConcurrentHashMap<>();
    private volatile BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private AdvertisingSet announcing;
    private int score;
    private String problem = "Bluetooth is starting";
    private long started;

    /** announcement: the UUID for this score. changed: state() is different now. */
    BluetoothReceiver(Receiver receiver, IntFunction<UUID> announcement, int score, Runnable changed) {
        this.receiver = receiver;
        this.announcement = announcement;
        this.score = score;
        this.changed = changed;
    }

    void start(Context context) {
        started = SystemClock.elapsedRealtime();
        try {
            open(context);
        } catch (RuntimeException e) {  // Bluetooth was just switched off
            Log.w(TAG, "starting", e);
            problem("Bluetooth could not start");
        }
    }

    private void open(Context context) {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        advertiser = manager.getAdapter().getBluetoothLeAdvertiser();
        server = manager.openGattServer(context.getApplicationContext(), callback);
        if (advertiser == null || server == null) {
            problem("this phone can't announce itself");
            return;
        }
        BluetoothGattService service = new BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        for (UUID each : new UUID[]{MESSAGE, SELECT}) {
            service.addCharacteristic(new BluetoothGattCharacteristic(each, BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE));
        }
        service.addCharacteristic(new BluetoothGattCharacteristic(ANSWER, BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ));
        if (!server.addService(service)) {  // goes on in onServiceAdded
            problem("Bluetooth could not start");
        }
        main.postDelayed(closeIdle, CHECK_MS);
    }

    /** Safe to call more than once. What was received is saved already. */
    void stop() {
        BluetoothGattServer current = server;
        server = null;
        main.removeCallbacksAndMessages(null);
        try {
            if (advertiser != null) {
                advertiser.stopAdvertisingSet(advertising);
            }
            if (current != null) {
                for (Phone phone : phones.values()) {
                    current.cancelConnection(phone.device);
                }
                current.close();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Bluetooth was off already", e);
        }
        phones.clear();
        advertiser = null;
        announcing = null;
    }

    /** It didn't start, and won't by itself any more: stop it, and make a new one. */
    boolean stuck() {
        return problem != null && SystemClock.elapsedRealtime() - started > START_MS;
    }

    /** A problem that the user may solve: Android has no announcement left. */
    static final String BUSY = "other apps keep Bluetooth busy";

    /** Null while this phone is receiving; otherwise why not. */
    String problem() {
        return problem;
    }

    /** Changes the announcement without a new start: that would give it another address, which a hunter's phone may just have chosen. */
    void score(int now) {
        if (now != score) {
            score = now;
            if (announcing != null) {
                announcing.setAdvertisingData(data());
            }
        }
    }

    private AdvertiseData data() {
        return new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(announcement.apply(score))).build();
    }

    private void problem(String text) {
        problem = text;
        if (text != null) {
            Log.w(TAG, "not receiving: " + text);
        }
        changed.run();
    }

    private final Runnable closeIdle = new Runnable() {
        @Override
        public void run() {
            BluetoothGattServer current = server;
            if (current == null) {
                return;
            }
            for (Phone phone : phones.values()) {
                if (phone.connection.isIdle(SystemClock.elapsedRealtime())) {
                    Log.i(TAG, "a connection was idle, closing it");
                    phones.remove(phone.device.getAddress());
                    current.cancelConnection(phone.device);
                }
            }
            main.postDelayed(this, CHECK_MS);
        }
    };

    private void announce() {
        if (server == null || advertiser == null) {
            return;
        }
        try {
            advertiser.startAdvertisingSet(new AdvertisingSetParameters.Builder().setLegacyMode(true).setConnectable(true).setScannable(true)
                    .setInterval(AdvertisingSetParameters.INTERVAL_LOW).setTxPowerLevel(AdvertisingSetParameters.TX_POWER_MEDIUM).build(),
                    data(), null, null, null, advertising);
        } catch (RuntimeException e) {  // Bluetooth was just switched off
            Log.w(TAG, "announcing", e);
            problem("Bluetooth could not start");
        }
    }

    /** Comes on the main thread. */
    private final AdvertisingSetCallback advertising = new AdvertisingSetCallback() {
        @Override
        public void onAdvertisingSetStarted(AdvertisingSet set, int power, int status) {
            if (server == null) {
                return;
            }
            if (status != ADVERTISE_SUCCESS) {
                problem(status == ADVERTISE_FAILED_TOO_MANY_ADVERTISERS ? BUSY
                        : "this phone could not announce itself (Bluetooth error " + status + ")");
                return;
            }
            announcing = set;
            set.setAdvertisingData(data());  // the score may have changed meanwhile
            Log.i(TAG, "announcing");
            problem(null);
        }
    };

    /** Comes on threads of Bluetooth. */
    private final BluetoothGattServerCallback callback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            main.post(() -> {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    announce();
                } else {
                    problem("Bluetooth could not start (error " + status + ")");
                }
            });
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int state) {
            // Android tells this about every connection of the phone, such as a watch. Ours are those that send something, see connection().
            Phone gone = state == BluetoothProfile.STATE_CONNECTED ? null : phones.remove(device.getAddress());
            if (gone != null) {
                Log.i(TAG, "a sender is gone, status " + status + ", others: " + phones.size());
            }
            if (state == BluetoothProfile.STATE_CONNECTED || gone != null) {
                main.post(() -> {
                    if (announcing != null) {
                        announcing.enableAdvertising(true, 0, 0);  // some phones stop announcing when someone connects
                    }
                });
            }
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            connection(device).packet(mtu);
        }

        private Receiver.Connection connection(BluetoothDevice device) {
            return phones.computeIfAbsent(device.getAddress(), address -> {
                Log.i(TAG, "a sender is here");
                main.post(() -> {
                    BluetoothGattServer current = server;
                    if (current != null) {
                        current.connect(device, false);  // it is connected already, but without this Android ignores cancelConnection
                    }
                });
                return new Phone(device, receiver.new Connection(SystemClock.elapsedRealtime()));
            }).connection;
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int id, BluetoothGattCharacteristic characteristic,
                boolean prepared, boolean reply, int offset, byte[] value) {
            long now = SystemClock.elapsedRealtime();
            int status = BluetoothGatt.GATT_FAILURE;
            if (prepared || offset != 0) {
                status = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
            } else if (MESSAGE.equals(characteristic.getUuid()) ? connection(device).write(value, now)
                    : SELECT.equals(characteristic.getUuid()) && connection(device).select(value, now)) {
                status = BluetoothGatt.GATT_SUCCESS;
            }
            BluetoothGattServer current = server;
            if (reply && current != null) {
                current.sendResponse(device, id, status, 0, null);
            }
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int id, int offset, BluetoothGattCharacteristic characteristic) {
            byte[] value = connection(device).read(SystemClock.elapsedRealtime());
            BluetoothGattServer current = server;
            if (current == null) {
                return;
            }
            // Long values are read in several requests, each with a higher offset.
            if (offset > value.length) {
                current.sendResponse(device, id, BluetoothGatt.GATT_INVALID_OFFSET, offset, null);
            } else {
                current.sendResponse(device, id, BluetoothGatt.GATT_SUCCESS, offset, Arrays.copyOfRange(value, offset, value.length));
            }
        }
    };
}
