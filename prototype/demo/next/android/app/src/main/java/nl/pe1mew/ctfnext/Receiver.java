package nl.pe1mew.ctfnext;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;

/**
 * The side that receives messages over Bluetooth, without Bluetooth itself; see PROTOCOL.md, section 3. Every connected phone has its own
 * Connection, so that several can hand in at once.
 */
final class Receiver {
    /** Forget a message, or a connection, on which nothing happened for this long. */
    static final long IDLE_MS = 15_000;
    /** Of each write and read, Bluetooth itself needs this much. */
    static final int OVERHEAD = 3;
    private static final int SMALLEST = 23;

    private final Function<byte[], Leader.Received> act;
    private final Executor worker;

    /** act: Leader.receive. worker: not the thread of Bluetooth, because checking 500 tokens takes a while. */
    Receiver(Function<byte[], Leader.Received> act, Executor worker) {
        this.act = act;
        this.worker = worker;
    }

    final class Connection {
        private Parts parts = new Parts();
        private List<byte[]> answer;
        private int selected, packet = SMALLEST, message;
        private long last;

        Connection(long now) {
            last = now;
        }

        /** The largest packet of this connection (MTU). */
        synchronized void packet(int size) {
            packet = Math.max(SMALLEST, size);
        }

        /** Part of a message. False: the write must fail. */
        synchronized boolean write(byte[] part, long now) {
            boolean first = part.length > 1 && part[0] == 0 && part[1] == 0;
            if (first || isIdle(now)) {
                parts = new Parts();
                answer = null;
                selected = 0;
                message++;  // an answer that is still being made is for nobody now
            }
            last = now;
            byte[] whole;
            try {
                whole = parts.add(part);
            } catch (Parts.WrongPart e) {
                return false;
            }
            if (whole != null) {
                int number = message;
                try {
                    worker.execute(() -> {
                        Leader.Received received = act.apply(whole);  // saved from here on, also if this phone is gone
                        ready(number, received);
                    });
                } catch (RejectedExecutionException e) {  // this phone just stopped receiving
                    return false;
                }
            }
            return true;
        }

        private synchronized void ready(int number, Leader.Received received) {
            if (number == message) {
                answer = received.parts(packet - OVERHEAD);
            }
        }

        /** Which part of the answer comes next. False: there is no such part. */
        synchronized boolean select(byte[] value, long now) {
            last = now;
            if (value.length != 2) {
                return false;
            }
            int number = ByteBuffer.wrap(value).getShort() & 0xFFFF;
            if (number >= (answer == null ? 1 : answer.size())) {
                return false;
            }
            selected = number;
            return true;
        }

        /** The selected part of the answer. Empty if it isn't ready yet. */
        synchronized byte[] read(long now) {
            last = now;
            return answer == null ? new byte[0] : answer.get(selected);
        }

        synchronized boolean isIdle(long now) {
            return now - last > IDLE_MS;
        }
    }
}
