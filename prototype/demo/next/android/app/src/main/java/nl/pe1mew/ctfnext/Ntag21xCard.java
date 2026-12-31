package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.util.Arrays;

/** An NTAG213, 215 or 216. It has no key: anyone can read, copy or erase its token. The length is the public status too. */
public final class Ntag21xCard implements GameCard {
    private static final int READ = 0x30, WRITE = 0xA2, ACK = 0x0A;
    private static final int CAPABILITY = 3, GAME = 15, MARKER = 16, BODY = 17, BODY_PAGES = 23, LAYOUT = 3;
    private final Ntag424.Link link;

    public Ntag21xCard(Ntag424.Link link) {
        this.link = link;
    }

    /** Reads four pages at once; the card always gives that many. */
    private byte[] read(int page) throws IOException {
        byte[] reply = link.transceive(new byte[]{READ, (byte) page});
        if (reply == null || reply.length != 16) {
            throw new IOException("no good answer from the card");
        }
        return reply;
    }

    @Override
    public boolean isGameCard() throws IOException {
        int size = read(CAPABILITY)[2] & 0xFF;
        if (size != 0x12 && size != 0x3E && size != 0x6D) {  // NTAG213, 215 and 216
            return false;
        }
        byte[] page = read(GAME);
        return page[0] == 'C' && page[1] == 'F' && page[2] == LAYOUT;
    }

    @Override
    public boolean restored(byte[] token) throws IOException {
        byte[] contents = contents();
        return (contents[0] & 0xFF) != token.length || !Arrays.equals(Arrays.copyOfRange(contents, 1, 1 + token.length), token);
    }

    @Override
    public byte[] open(byte[] tokenFileKey, byte[] uid) throws IOException {
        return contents();
    }

    private byte[] contents() throws IOException {
        byte[] result = new byte[1 + 4 * BODY_PAGES];
        result[0] = read(MARKER)[0];
        if (result[0] == 0) {
            return result;  // a write that broke off can leave zeros, and those count as empty
        }
        for (int page = 0; page < BODY_PAGES; page += 4) {
            System.arraycopy(read(BODY + page), 0, result, 1 + 4 * page, Math.min(16, 4 * (BODY_PAGES - page)));
        }
        return result;
    }

    /** One page decides (F3). Never write it for another reason: if that breaks off, the token is gone. */
    @Override
    public void empty() throws IOException, Ntag424.CardException {
        byte[] reply = link.transceive(new byte[]{(byte) WRITE, MARKER, 0, 0, 0, 0});
        if (reply == null || reply.length != 1 || (reply[0] & 0x0F) != ACK) {
            throw new Ntag424.CardException("the card refused to be emptied", 0);
        }
        if (!Arrays.equals(Arrays.copyOf(read(MARKER), 4), new byte[4])) {
            throw new IOException("the card is not empty yet");
        }
    }

    @Override
    public void showEmpty() {
        // The length is the public status as well.
    }
}
