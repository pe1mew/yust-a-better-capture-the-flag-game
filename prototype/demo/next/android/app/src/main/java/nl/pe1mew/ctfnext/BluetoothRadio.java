package nl.pe1mew.ctfnext;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** One Bluetooth connection to the phone that receives. For one thread, not the main one: everything waits until it is done. */
@SuppressLint("MissingPermission")  // the screen asks for permission before it makes this
final class BluetoothRadio implements Sender.Radio {
    private static final long CONNECT_MS = 15_000, STEP_MS = 10_000;
    private static final String TAG = "ctfnext";
    private static final int LARGEST = 517, SMALLEST = 23;

    private enum Kind {CONNECTED, LOST, PACKET, SERVICES, WRITTEN, READ}

    private static final class Event {
        final Kind kind;
        final int status, number;
        final byte[] value;

        Event(Kind kind, int status, int number, byte[] value) {
            this.kind = kind;
            this.status = status;
            this.number = number;
            this.value = value;
        }
    }

    private final Context context;
    private final BluetoothDevice device;
    private final LinkedBlockingQueue<Event> events = new LinkedBlockingQueue<>();
    private BluetoothGatt gatt;
    private BluetoothGattService service;

    BluetoothRadio(Context context, BluetoothDevice device) {
        this.context = context;
        this.device = device;
    }

    @Override
    public int connect() throws IOException, InterruptedException {
        long start = SystemClock.elapsedRealtime(), until = start + CONNECT_MS;
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) {
            throw new IOException("Bluetooth is off");
        }
        await(Kind.CONNECTED, until);
        int packet = SMALLEST;
        if (gatt.requestMtu(LARGEST)) {
            packet = await(Kind.PACKET, until).number;
        }
        if (!gatt.discoverServices()) {
            throw new IOException("could not ask for the services");
        }
        await(Kind.SERVICES, until);
        service = gatt.getService(BluetoothReceiver.SERVICE);
        if (service == null) {
            throw new IOException("the service is not there");
        }
        Log.i(TAG, "connected in " + (SystemClock.elapsedRealtime() - start) + " ms, packets of " + packet);
        return packet - Receiver.OVERHEAD;
    }

    @Override
    public void write(byte[] part) throws IOException, InterruptedException {
        write(BluetoothReceiver.MESSAGE, part);
    }

    @Override
    public void select(byte[] part) throws IOException, InterruptedException {
        write(BluetoothReceiver.SELECT, part);
    }

    @SuppressWarnings("deprecation")  // the newer way does not exist before Android 13
    private void write(UUID where, byte[] value) throws IOException, InterruptedException {
        BluetoothGattCharacteristic characteristic = characteristic(where);
        characteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        characteristic.setValue(value);
        if (!gatt.writeCharacteristic(characteristic)) {
            throw new IOException("could not write");
        }
        await(Kind.WRITTEN, SystemClock.elapsedRealtime() + STEP_MS);
    }

    @Override
    public byte[] read() throws IOException, InterruptedException {
        if (!gatt.readCharacteristic(characteristic(BluetoothReceiver.ANSWER))) {
            throw new IOException("could not read");
        }
        return await(Kind.READ, SystemClock.elapsedRealtime() + STEP_MS).value;
    }

    private BluetoothGattCharacteristic characteristic(UUID which) throws IOException {
        BluetoothGattCharacteristic found = service.getCharacteristic(which);
        if (found == null) {
            throw new IOException("the service is not complete");
        }
        return found;
    }

    @Override
    public void close() {
        if (gatt != null) {
            try {
                gatt.disconnect();
                gatt.close();
            } catch (RuntimeException e) {
                Log.w(TAG, "closing the connection", e);
            }
            gatt = null;
        }
    }

    private Event await(Kind kind, long until) throws IOException, InterruptedException {
        while (true) {
            Event event = events.poll(Math.max(0, until - SystemClock.elapsedRealtime()), TimeUnit.MILLISECONDS);
            if (event == null) {
                throw new IOException("waited too long for " + kind);
            }
            if (event.kind == Kind.LOST || event.kind == kind && event.status != BluetoothGatt.GATT_SUCCESS) {
                throw new IOException(event.kind + ", status " + event.status);
            }
            if (event.kind == kind) {
                return event;
            }
        }
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int state) {
            boolean good = state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS;
            events.add(new Event(good ? Kind.CONNECTED : Kind.LOST, status, 0, null));
        }

        @Override
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            // If a larger packet was refused, the smallest one still works.
            events.add(new Event(Kind.PACKET, BluetoothGatt.GATT_SUCCESS, status == BluetoothGatt.GATT_SUCCESS ? mtu : SMALLEST, null));
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            events.add(new Event(Kind.SERVICES, status, 0, null));
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            events.add(new Event(Kind.WRITTEN, status, 0, null));
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            byte[] value = characteristic.getValue();
            events.add(new Event(Kind.READ, status, 0, value == null ? new byte[0] : value.clone()));
        }
    };
}
