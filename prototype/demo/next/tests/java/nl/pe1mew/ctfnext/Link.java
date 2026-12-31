package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.concurrent.RejectedExecutionException;

/** A pretended Bluetooth connection between the app's Sender and its Receiver, with a pretended clock. For AppRunner. */
final class Link {
    /** What goes wrong, in every connection that has something wrong. */
    enum Fault {
        /** The connection breaks before this step. */ BEFORE,
        /** The step still arrives at the other side, but the sender doesn't hear that. */ AFTER,
        /** As BEFORE, and after that no connection can be made any more. */ GONE,
        /** Every step takes 9 seconds. */ SLOW,
        /** The receiver stopped, and does nothing with a message. */ STOPPED,
        /** At this step something else happens on the sender's phone. */ MEANWHILE,
        /** The receiver never has an answer. */ SILENT,
        /** The answer to a part of the message is changed. */ DAMAGED
    }

    static final class Clock implements Sender.Clock {
        long now;

        @Override
        public long ms() {
            return now;
        }

        @Override
        public void sleep(long ms) {
            now += ms;
        }
    }

    final Deque<Runnable> work = new ArrayDeque<>();
    final Clock clock = new Clock();
    private final Receiver receiver;
    Runnable meanwhile;
    private final int packet, step, broken;
    private final Fault fault;
    /** Connections made, steps in the last one, and those that were closed. */
    int connections, steps, closed;

    /** The first connections, as many as broken, go wrong at this step. */
    Link(Leader leader, int packet, Fault fault, int step, int broken) {
        receiver = new Receiver(leader::receive, task -> {
            if (fault == Fault.STOPPED) {
                throw new RejectedExecutionException();
            }
            work.add(task);
        });
        this.packet = packet;
        this.fault = fault;
        this.step = step;
        this.broken = broken;
    }

    void workNow() {
        while (!work.isEmpty()) {
            work.remove().run();
        }
    }

    Sender.Radio open() {
        connections++;
        steps = 0;
        boolean bad = connections <= broken;
        return new Sender.Radio() {
            private Receiver.Connection connection;
            private int emptyReads;

            /** Returns whether this step must fail after it was done. */
            private boolean step() throws IOException {
                clock.now += bad && fault == Fault.SLOW ? 9_000 : 20;
                boolean now = bad && steps == (fault == Fault.GONE && connections > 1 ? 0 : step);
                steps++;
                if (now && fault == Fault.MEANWHILE) {
                    meanwhile.run();
                }
                if (now && (fault == Fault.BEFORE || fault == Fault.GONE)) {
                    throw new IOException("cut");
                }
                return now && fault == Fault.AFTER;
            }

            private void end(boolean lost) throws IOException {
                if (lost) {
                    throw new IOException("cut");
                }
            }

            @Override
            public int connect() throws IOException {
                boolean lost = step();
                connection = receiver.new Connection(clock.now);
                connection.packet(packet);
                end(lost);
                return packet - Receiver.OVERHEAD;
            }

            @Override
            public void write(byte[] part) throws IOException {
                boolean lost = step();
                if (part.length > packet - Receiver.OVERHEAD || !connection.write(part, clock.now)) {
                    throw new IOException("the write failed");
                }
                end(lost);
            }

            @Override
            public void select(byte[] part) throws IOException {
                boolean lost = step();
                if (!connection.select(part, clock.now)) {
                    throw new IOException("the write failed");
                }
                end(lost);
            }

            @Override
            public byte[] read() throws IOException {
                boolean lost = step();
                byte[] value = connection.read(clock.now);
                emptyReads = value.length == 0 ? emptyReads + 1 : 0;
                if (emptyReads == 2 && !(bad && fault == Fault.SILENT)) {
                    workNow();
                }
                end(lost);
                if (bad && fault == Fault.DAMAGED && value.length > 0) {
                    value = Arrays.copyOf(value, value.length);
                    value[value.length - 1] ^= 1;
                }
                return value;
            }

            @Override
            public void close() {
                closed++;
                workNow();  // the receiver goes on with a message that came in completely, also if the sender is gone
            }
        };
    }
}
