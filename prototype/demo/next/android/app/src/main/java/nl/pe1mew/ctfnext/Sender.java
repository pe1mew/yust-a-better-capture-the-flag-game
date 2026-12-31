package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.security.GeneralSecurityException;

/**
 * The side that sends over Bluetooth, without Bluetooth itself: sends all messages of a hand-in or a visit to the Game Master, and tries
 * again after a broken connection. See
 * PROTOCOL.md, section 3. That is always safe (H5).
 */
final class Sender {
    static final long KEEP_TRYING_MS = 60_000, PAUSE_MS = 2_000, ANSWER_MS = 20_000, LOOK_AGAIN_MS = 200;
    /** One message with its answer. Otherwise a receiver that is very slow, or false, could keep this phone busy for hours. */
    static final long EXCHANGE_MS = 120_000;

    /**
     * What there is to send: HandIn or Visit. Ask for next(), send it, and give the answer to accept(), until next() is null. After a broken
     * connection, just ask for next() again.
     */
    interface Work {
        Message next() throws GeneralSecurityException;

        /** Returns a status for each token that was in the message. */
        int[] accept(byte[] answer) throws GeneralSecurityException, Message.Refusal;

        /** Everything was sent and answered. */
        boolean finished();
    }

    /** One connection to the receiver. An IOException means that it broke, or that something took too long. */
    interface Radio {
        /** Returns how many bytes fit in one write. */
        int connect() throws IOException, InterruptedException;

        void write(byte[] part) throws IOException, InterruptedException;

        void select(byte[] part) throws IOException, InterruptedException;

        byte[] read() throws IOException, InterruptedException;

        /** Never throws; also after a connection that failed. */
        void close();
    }

    interface Radios {
        Radio open();
    }

    interface Clock {
        long ms();

        void sleep(long ms) throws InterruptedException;
    }

    static final class Result {
        /** How many tokens got each status of HandIn. Those were handed in, also if the rest failed. */
        final int[] statuses = new int[4];
        /** Everything was handed in, or said. */
        boolean finished;
        /** 0, or why the receiver refused: one of those in Message. */
        int refusal;
        /** What went wrong the last time, for the log. */
        Exception problem;

        int total() {
            return statuses[HandIn.ACCEPTED] + statuses[HandIn.ALREADY_ACCEPTED] + statuses[HandIn.REFUSED];
        }
    }

    private final Radios radios;
    private final Clock clock;
    /** Held while the phone saves: stopping in the middle of that could leave half a change. */
    private final Object saving = new Object();
    /**
     * Called once, on the thread in send(), when the receiver couldn't read this phone for the second time. Trying goes on, because a stranger
     * can answer that too, but the user can already do something about it.
     */
    Runnable cantRead = () -> { };
    /** The thread in send(). */
    private Thread busy;

    Sender(Radios radios, Clock clock) {
        this.radios = radios;
        this.clock = clock;
    }

    /**
     * Returns when all is sent, the receiver refused, or a minute went by without success. A StorageException means that this phone
     * can't save; what it didn't save is simply handed in again the next time.
     */
    Result send(Work work) throws InterruptedException {
        synchronized (saving) {
            busy = Thread.currentThread();
        }
        try {
            return sendAll(work);
        } finally {
            synchronized (saving) {
                busy = null;
                Thread.interrupted();  // what comes after this isn't stopped any more
            }
        }
    }

    /** From another thread. send() then ends with an InterruptedException, but never in the middle of saving. */
    void stop() {
        synchronized (saving) {
            if (busy != null) {
                busy.interrupt();
            }
        }
    }

    private Message next(Work work) throws GeneralSecurityException, InterruptedException {
        synchronized (saving) {
            goOn();
            return work.next();
        }
    }

    private int[] accept(Work work, byte[] answer) throws GeneralSecurityException, Message.Refusal, InterruptedException {
        synchronized (saving) {
            goOn();
            return work.accept(answer);
        }
    }

    private static void goOn() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("stopped");
        }
    }

    private Result sendAll(Work work) throws InterruptedException {
        Result result = new Result();
        long until = clock.ms() + KEEP_TRYING_MS;
        int unread = 0;
        while (true) {
            Radio radio = radios.open();
            try {
                int size = radio.connect();
                for (Message message = next(work); message != null; message = next(work)) {
                    for (int status : accept(work, exchange(radio, size, message.bytes))) {
                        result.statuses[status]++;
                    }
                    until = clock.ms() + KEEP_TRYING_MS;
                    unread = 0;
                }
                result.finished = work.finished();
                result.problem = null;
                return result;
            } catch (Message.Refusal e) {  // signed by the receiver's key, so trying again is of no use
                result.refusal = e.reason;
                result.problem = e;
                return result;
            } catch (IOException | GeneralSecurityException | Parts.WrongPart e) {
                result.problem = e;
                if (e instanceof Parts.WrongPart && ((Parts.WrongPart) e).unreadable && ++unread == 2) {
                    try {
                        cantRead.run();
                    } catch (RuntimeException ignored) {  // a message on the screen must not end the hand-in
                    }
                }
            } finally {
                radio.close();
            }
            if (clock.ms() + PAUSE_MS >= until) {
                return result;
            }
            clock.sleep(PAUSE_MS);
        }
    }

    private byte[] exchange(Radio radio, int size, byte[] message) throws IOException, InterruptedException, Parts.WrongPart {
        long end = clock.ms() + EXCHANGE_MS;
        for (byte[] part : Parts.cut(message, size)) {
            inTime(end);
            radio.write(part);
        }
        long until = clock.ms() + ANSWER_MS;
        Parts answer = new Parts();
        for (int number = 0; ; number++) {
            inTime(end);
            radio.select(new byte[]{(byte) (number >> 8), (byte) number});
            byte[] part = radio.read();
            while (part.length == 0) {
                if (clock.ms() >= until) {
                    throw new IOException("the answer did not come");
                }
                clock.sleep(LOOK_AGAIN_MS);
                part = radio.read();
            }
            byte[] whole = answer.add(part);
            if (whole != null) {
                return whole;
            }
        }
    }

    private void inTime(long end) throws IOException {
        if (clock.ms() >= end) {
            throw new IOException("it takes too long");
        }
    }
}
