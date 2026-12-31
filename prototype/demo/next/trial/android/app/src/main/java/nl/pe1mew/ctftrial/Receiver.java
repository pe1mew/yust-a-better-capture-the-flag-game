package nl.pe1mew.ctftrial;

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
import android.os.ParcelUuid;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** The leader's side: announces itself, and takes messages from everyone who connects. */
@SuppressLint("MissingPermission")
final class Receiver {
    private static final class Session {
        Formats.Joiner message = new Formats.Joiner();
        byte[] answer;
        int part, mtu = 23;
        long started;
    }

    private final Consumer<String> log;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;

    Receiver(Consumer<String> log) {
        this.log = log;
    }

    void start(Context context) {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        advertiser = manager.getAdapter().getBluetoothLeAdvertiser();
        server = manager.openGattServer(context, callback);
        if (advertiser == null || server == null) {
            log.accept("FAIL: Bluetooth is off or can't announce");
            return;
        }
        BluetoothGattService service = new BluetoothGattService(Formats.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        service.addCharacteristic(new BluetoothGattCharacteristic(Formats.MESSAGE,
                BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
        service.addCharacteristic(new BluetoothGattCharacteristic(Formats.SELECT,
                BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
        service.addCharacteristic(new BluetoothGattCharacteristic(Formats.ANSWER,
                BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ));
        server.addService(service);
    }

    void stop() {
        if (advertiser != null) {
            advertiser.stopAdvertising(advertising);
        }
        if (server != null) {
            server.close();
        }
    }

    private final AdvertiseCallback advertising = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settings) {
            log.accept("announcing");
        }

        @Override
        public void onStartFailure(int error) {
            log.accept("FAIL: could not announce, error " + error);
        }
    };

    private final BluetoothGattServerCallback callback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            advertiser.startAdvertising(new AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setConnectable(true).build(),
                    new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(Formats.ANNOUNCED)).build(), advertising);
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int state) {
            if (state != BluetoothProfile.STATE_CONNECTED && sessions.remove(device.getAddress()) != null) {
                log.accept("a sender disconnected");
            }
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            session(device).mtu = mtu;
        }

        private Session session(BluetoothDevice device) {
            return sessions.computeIfAbsent(device.getAddress(), address -> new Session());
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int id, BluetoothGattCharacteristic characteristic,
                boolean prepared, boolean reply, int offset, byte[] value) {
            Session session = session(device);
            int status = BluetoothGatt.GATT_SUCCESS;
            byte[] whole = null;
            try {
                if (prepared || offset != 0) {
                    log.accept("FAIL: a write came in pieces");
                    status = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                } else if (Formats.MESSAGE.equals(characteristic.getUuid())) {
                    if (value.length > 1 && value[0] == 0 && value[1] == 0) {
                        session.message = new Formats.Joiner();
                        session.answer = null;
                        session.started = SystemClock.elapsedRealtime();
                        log.accept("receiving, MTU " + session.mtu + ", parts of " + value.length + ", senders now: "
                                + sessions.size());
                    }
                    whole = session.message.add(value);
                } else {
                    session.part = (value[0] & 0xFF) << 8 | value[1] & 0xFF;
                }
            } catch (RuntimeException e) {
                log.accept("FAIL: " + e.getMessage());
                status = BluetoothGatt.GATT_FAILURE;
            }
            if (reply) {
                server.sendResponse(device, id, status, 0, null);
            }
            if (whole != null) {
                log.accept("received " + whole.length + " bytes in " + (SystemClock.elapsedRealtime() - session.started) + " ms");
                session.answer = Formats.receipt(whole);
            }
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int id, int offset,
                BluetoothGattCharacteristic characteristic) {
            Session session = session(device);
            byte[] value = session.answer == null || session.part >= Formats.parts(session.answer, Formats.PART) ? new byte[0]
                    : Formats.part(session.answer, session.part, Formats.PART);
            if (offset > value.length) {
                server.sendResponse(device, id, BluetoothGatt.GATT_INVALID_OFFSET, offset, null);
            } else {
                server.sendResponse(device, id, BluetoothGatt.GATT_SUCCESS, offset, Arrays.copyOfRange(value, offset, value.length));
            }
        }
    };
}
