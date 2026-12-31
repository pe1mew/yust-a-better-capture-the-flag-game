package nl.pe1mew.ctftrial;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;
import android.os.SystemClock;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** The hunter's side: looks for the leader, connects, sends a message and reads the answer. Runs on its own thread. */
@SuppressLint("MissingPermission")
final class Sender extends Thread {
    /** What Bluetooth reports back: a kind of event, whether it went well, and a value. */
    private static final class Event {
        final String kind;
        final int status;
        final Object value;

        Event(String kind, int status, Object value) {
            this.kind = kind;
            this.status = status;
            this.value = value;
        }
    }

    private final Context context;
    private final int runs;
    private final BluetoothDevice known;
    private final Consumer<String> log;
    private final LinkedBlockingQueue<Event> events = new LinkedBlockingQueue<>();
    private volatile boolean stopped;

    /** known: the leader that was chosen on Android's screen, or null to look for one. */
    Sender(Context context, int runs, BluetoothDevice known, Consumer<String> log) {
        this.known = known;
        this.context = context;
        this.runs = runs;
        this.log = log;
    }

    void end() {
        stopped = true;
        interrupt();
    }

    @Override
    public void run() {
        int good = 0;
        for (int run = 1; run <= runs && !stopped; run++) {
            long deadline = SystemClock.elapsedRealtime() + 60_000;
            for (int attempt = 1; !stopped; attempt++) {
                try {
                    log.accept("run " + run + ": OK, " + send());
                    good++;
                    break;
                } catch (IOException | RuntimeException e) {
                    log.accept("run " + run + ", attempt " + attempt + ": " + e.getMessage());
                    if (SystemClock.elapsedRealtime() > deadline) {
                        log.accept("run " + run + ": FAIL, gave up");
                        break;
                    }
                    SystemClock.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
        log.accept("DONE: " + good + " of " + runs + " went well");
    }

    private String send() throws IOException, InterruptedException {
        byte[] message = Formats.random(Formats.HAND_IN);
        long start = SystemClock.elapsedRealtime();
        BluetoothDevice device = known == null ? find() : known;
        long found = SystemClock.elapsedRealtime();
        events.clear();
        BluetoothGatt gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE);
        try {
            await("connected", 15_000);
            int size = 20;
            if (gatt.requestMtu(517)) {
                size = Math.min(Formats.PART, (int) await("mtu", 10_000) - 3);
            }
            if (!gatt.discoverServices()) {
                throw new IOException("could not ask for the services");
            }
            await("services", 15_000);
            BluetoothGattService service = gatt.getService(Formats.SERVICE);
            if (service == null) {
                throw new IOException("the service is not there");
            }
            long ready = SystemClock.elapsedRealtime();
            int parts = Formats.parts(message, size);
            for (int n = 0; n < parts; n++) {
                write(gatt, service, Formats.MESSAGE, Formats.part(message, n, size));
            }
            long sent = SystemClock.elapsedRealtime();
            Formats.Joiner answer = new Formats.Joiner();
            byte[] whole = null;
            for (int n = 0; whole == null; n++) {
                write(gatt, service, Formats.SELECT, new byte[]{(byte) (n >> 8), (byte) n});
                byte[] part = read(gatt, service);
                while (part.length == 0) {
                    if (SystemClock.elapsedRealtime() - sent > 20_000) {
                        throw new IOException("the answer did not come");
                    }
                    sleep(200);
                    part = read(gatt, service);
                }
                whole = answer.add(part);
            }
            if (!Formats.matches(whole, message)) {
                throw new IOException("the message arrived damaged");
            }
            long end = SystemClock.elapsedRealtime();
            return "found " + (found - start) + " ms, connected " + (ready - found) + " ms, sent " + (sent - ready) + " ms in "
                    + parts + " parts of " + size + ", answer " + (end - sent) + " ms, total " + (end - start) + " ms";
        } finally {
            gatt.disconnect();
            gatt.close();
        }
    }

    private BluetoothDevice find() throws IOException, InterruptedException {
        BluetoothLeScanner scanner = context.getSystemService(BluetoothManager.class).getAdapter().getBluetoothLeScanner();
        if (scanner == null) {
            throw new IOException("Bluetooth is off");
        }
        events.clear();
        ScanCallback seen = new ScanCallback() {
            private boolean told;

            @Override
            public void onScanResult(int type, ScanResult result) {
                if (!told) {
                    told = true;
                    log.accept("announcement: " + Formats.hex(result.getScanRecord().getBytes()));
                }
                events.add(new Event("found", 0, result.getDevice()));
            }

            @Override
            public void onScanFailed(int error) {
                events.add(new Event("found", error, null));
            }
        };
        // Everything of the announcement except the score.
        ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(Formats.ANNOUNCED),
                ParcelUuid.fromString("ffffffff-ffff-ffff-ffff-ffffffff0000")).build();
        scanner.startScan(Collections.singletonList(filter),
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), seen);
        try {
            return (BluetoothDevice) await("found", 20_000);
        } finally {
            scanner.stopScan(seen);
        }
    }

    @SuppressWarnings("deprecation")  // the newer way does not exist before Android 13
    private void write(BluetoothGatt gatt, BluetoothGattService service, UUID where, byte[] value)
            throws IOException, InterruptedException {
        BluetoothGattCharacteristic characteristic = service.getCharacteristic(where);
        characteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        characteristic.setValue(value);
        if (!gatt.writeCharacteristic(characteristic)) {
            throw new IOException("could not write");
        }
        await("written", 10_000);
    }

    private byte[] read(BluetoothGatt gatt, BluetoothGattService service) throws IOException, InterruptedException {
        if (!gatt.readCharacteristic(service.getCharacteristic(Formats.ANSWER))) {
            throw new IOException("could not read");
        }
        return (byte[]) await("read", 10_000);
    }

    private Object await(String kind, long ms) throws IOException, InterruptedException {
        long end = SystemClock.elapsedRealtime() + ms;
        while (true) {
            Event event = events.poll(Math.max(0, end - SystemClock.elapsedRealtime()), TimeUnit.MILLISECONDS);
            if (event == null) {
                throw new IOException("waited too long for: " + kind);
            }
            if (event.kind.equals("lost") || event.kind.equals(kind) && event.status != 0) {
                throw new IOException(event.kind.equals("lost") ? "connection lost, status " + event.status
                        : kind + " failed, status " + event.status);
            }
            if (event.kind.equals(kind)) {
                return event.value;
            }
        }
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int state) {
            events.add(new Event(state == BluetoothProfile.STATE_CONNECTED && status == 0 ? "connected" : "lost", status, null));
        }

        @Override
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            events.add(new Event("mtu", status, mtu));
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            events.add(new Event("services", status, null));
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            events.add(new Event("written", status, null));
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            byte[] value = characteristic.getValue();
            events.add(new Event("read", status, value == null ? new byte[0] : value.clone()));
        }
    };
}
