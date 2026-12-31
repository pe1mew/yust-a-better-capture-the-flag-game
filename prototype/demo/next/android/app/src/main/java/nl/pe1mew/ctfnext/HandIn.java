package nl.pe1mew.ctfnext;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Handing in, seen from the sender: a hunter to the leader, or a receiver or leader to the Game Master. See PROTOCOL.md, section 5.
 *
 * Ask for next(), send it, and give the answer to accept(), until next() is null. After a broken connection, just ask for next() again:
 * that is a new message with the same tokens. Nothing on this phone changes without a good answer (H5). For one thread.
 */
public final class HandIn implements Sender.Work {
    /** What the receiver says of each token. */
    public static final int ACCEPTED = 1, ALREADY_ACCEPTED = 2, REFUSED = 3;
    static final int MAX_TOKENS = 500, TOKEN_RESULT = 6;

    /** Player or Leader. */
    interface From {
        /** Everything in front of the tokens, with a new sequence number that was stored. Null if there is another receiver now. */
        byte[] start(boolean more);

        /** The receiver has these. False if there is another receiver now, so that it doesn't count. */
        boolean handedIn(List<byte[]> tokens);
    }

    private final From from;
    private final byte[] receiver;
    private final Keys.Identity phone;
    private final List<List<byte[]>> batches = new ArrayList<>();
    private int done;
    private boolean stopped;
    private Message message;

    HandIn(From from, byte[] receiver, Keys.Identity phone, List<byte[]> tokens) {
        this.from = from;
        this.receiver = receiver;
        this.phone = phone;
        for (int at = 0; at == 0 || at < tokens.size(); at += MAX_TOKENS) {  // without tokens there is one empty message
            batches.add(new ArrayList<>(tokens.subList(at, Math.min(tokens.size(), at + MAX_TOKENS))));
        }
    }

    /** Null if there is nothing left to send, see finished(). A StorageException means that nothing may be sent. */
    @Override
    public Message next() throws GeneralSecurityException {
        message = null;
        if (stopped || done == batches.size()) {
            return null;
        }
        List<byte[]> tokens = batches.get(done);
        byte[] start = from.start(done + 1 < batches.size());
        if (start == null) {
            stopped = true;
            return null;
        }
        ByteBuffer content = ByteBuffer.allocate(start.length + 2 + tokens.size() * Token.SIZE).put(start).putShort((short) tokens.size());
        for (byte[] token : tokens) {
            content.put(token);
        }
        message = new Message(receiver, content.array(), phone);
        return message;
    }

    /**
     * The answer to the last message. Returns a status for each of its tokens, after saving that they were handed in. A
     * GeneralSecurityException means that this isn't the answer, and a StorageException that it could not be saved: try again.
     */
    @Override
    public int[] accept(byte[] answer) throws GeneralSecurityException, Message.Refusal {
        if (message == null) {
            throw new IllegalStateException("no message was sent");
        }
        List<byte[]> tokens = batches.get(done);
        int[] statuses = statuses(message.openAnswer(answer), message.content[0], tokens);
        stopped = !from.handedIn(tokens);
        done++;
        message = null;
        return statuses;
    }

    /**
     * Every token that was there when this hand-in started was handed in. Later ones need a new hand-in. If this is false and next() is
     * null, the player has another leader now: start again.
     */
    @Override
    public boolean finished() {
        return !stopped && done == batches.size();
    }

    /** The plain answer to a hand-in: the tokens that were sent, in the same order, each with a status. */
    static byte[] results(int kind, List<byte[]> tokens, int[] statuses) {
        ByteBuffer answer = ByteBuffer.allocate(3 + tokens.size() * TOKEN_RESULT).put((byte) kind).putShort((short) tokens.size());
        for (int i = 0; i < statuses.length; i++) {
            answer.put(tokens.get(i), 1, TOKEN_RESULT - 1).put((byte) statuses[i]);
        }
        return answer.array();
    }

    private static int[] statuses(byte[] plain, int kind, List<byte[]> tokens) throws GeneralSecurityException {
        int[] statuses = new int[tokens.size()];
        boolean right = plain.length == 3 + statuses.length * TOKEN_RESULT;
        for (int i = 0; right && i < statuses.length; i++) {
            statuses[i] = plain[2 + (i + 1) * TOKEN_RESULT];
            right = statuses[i] >= ACCEPTED && statuses[i] <= REFUSED;
        }
        if (!right || !Arrays.equals(plain, results(kind, tokens, statuses))) {
            throw new GeneralSecurityException("the answer is not about these tokens");
        }
        return statuses;
    }
}
