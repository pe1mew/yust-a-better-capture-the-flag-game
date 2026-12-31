package nl.pe1mew.ctfnext;

import java.io.File;
import java.security.GeneralSecurityException;

/**
 * What a leader does at the Game Master in one connection: join, tell whether the team is hunted, and hand in. For Sender. After a broken
 * connection it goes on where it was, and what this phone already saved stays.
 */
final class Visit implements Sender.Work {
    private static final int[] NO_TOKENS = {};

    private Keys.Identity phone;
    private Codes.Code code;
    private boolean hunted, refused, tokensToo;
    private File file, folder;
    private volatile Leader leader;
    private HandIn handIn;
    private Message message;
    /** The kind of team in the message that is on its way. */
    private int told;

    /** To join, with the code that the leader scanned. file and folder: as in Leader.join. */
    static Visit join(Codes.Code code, boolean hunted, File file, File folder) {
        Visit visit = new Visit();
        visit.code = code;
        visit.hunted = hunted;
        visit.file = file;
        visit.folder = folder;
        return visit;
    }

    /** By a leader who joined before. Tells what kind of team it is if the Game Master doesn't know yet. tokens: also hands in. */
    static Visit of(Leader leader, boolean tokens) {
        Visit visit = new Visit();
        visit.leader = leader;
        visit.tokensToo = tokens;
        return visit;
    }

    private Visit() {
    }

    /** Needed before next(). phone: this phone's own key, always the same one. */
    Visit by(Keys.Identity phone) {
        this.phone = phone;
        return this;
    }

    /** Null as long as this phone hasn't joined. */
    Leader leader() {
        return leader;
    }

    boolean handsIn() {
        return tokensToo;
    }

    /** Which Game Master to look for. */
    String gameId() {
        return leader != null ? leader.gameId() : Ntag424.hex(Codes.gameId(code.masterKey));
    }

    /** Another phone used the code, or the Game Master made a new one. */
    boolean refused() {
        return refused;
    }

    @Override
    public Message next() throws GeneralSecurityException {
        message = null;
        told = 0;
        if (refused) {
            return null;
        }
        if (leader == null) {
            message = Message.join(code, phone);
        } else if (leader.kind() != 0 && !leader.kindTold()) {
            told = leader.kind();
            message = leader.teamKind(told == Leader.HUNTED, phone);
        } else if (tokensToo) {
            if (handIn == null) {
                handIn = leader.handIn(phone);
            }
            return handIn.next();
        }
        return message;
    }

    @Override
    public int[] accept(byte[] answer) throws GeneralSecurityException, Message.Refusal {
        try {
            if (message == null) {
                return handIn.accept(answer);
            }
            byte[] plain = message.openAnswer(answer);
            if (told != 0) {
                if (!Leader.isKindStored(plain)) {
                    throw new GeneralSecurityException("the answer is not about the kind of team");
                }
                leader.kindWasTold(told);
            } else {
                joined(plain);
            }
            return NO_TOKENS;
        } catch (Message.Refusal e) {
            if (leader != null && e.reason == Message.NOT_ALLOWED) {  // N1
                leader.setReplaced();
            }
            throw e;
        }
    }

    private void joined(byte[] plain) throws GeneralSecurityException {
        try {
            Joined joined = Joined.read(plain);
            if (joined == null) {
                refused = true;
                return;
            }
            leader = Leader.join(file, joined, code.masterKey, folder);
        } catch (Codes.CodeException e) {
            throw new GeneralSecurityException("the answer is not valid", e);
        }
        leader.setKind(hunted ? Leader.HUNTED : Leader.HUNTERS);
    }

    @Override
    public boolean finished() {
        return leader != null && !refused && (leader.kind() == 0 || leader.kindTold()) && (!tokensToo || handIn != null && handIn.finished());
    }
}
