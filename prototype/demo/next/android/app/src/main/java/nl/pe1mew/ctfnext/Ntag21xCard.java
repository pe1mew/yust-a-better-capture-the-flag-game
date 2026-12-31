package nl.pe1mew.ctfnext;

import java.io.IOException;
import java.util.Arrays;

/** An NTAG213, 215 or 216. It has no key: anyone can read, copy or erase its token. The length is the public status too. */
public final class Ntag21xCard implements GameCard {
    private static final int READ = 0x30, WRITE = 0xA2, ACK = 0x0A;
    private static final int CAPABILITY = 3, GAME = 15, MARKER = 16, BODY = 17, BODY_PAGES = 23, LAYOUT = 3;
    private static final int MESSAGE = 4, MESSAGE_PAGES = 11;
    private final Ntag424.Link link;
    /** Page 15, or null if this is not one of our kinds of tag. */
    private byte[] mark;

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
        mark = null;
        int size = read(CAPABILITY)[2] & 0xFF;
        if (size != 0x12 && size != 0x3E && size != 0x6D) {  // NTAG213, 215 and 216
            return false;
        }
        mark = Arrays.copyOf(read(GAME), 4);
        return mark[0] == 'C' && mark[1] == 'F' && mark[2] == LAYOUT;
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
        System.arraycopy(pages(BODY, BODY_PAGES), 0, result, 1, 4 * BODY_PAGES);
        return result;
    }

    private byte[] pages(int first, int count) throws IOException {
        byte[] result = new byte[4 * count];
        for (int page = 0; page < count; page += 4) {
            System.arraycopy(read(first + page), 0, result, 4 * page, Math.min(16, 4 * (count - page)));
        }
        return result;
    }

    /** Only the page of the game, and those of the token: other pages could lock the tag for good (F4). */
    private void write(int first, byte[] data) throws IOException, Ntag424.CardException {
        if (first < GAME || first + data.length / 4 > BODY + BODY_PAGES) {
            throw new IllegalArgumentException("the game never writes there");
        }
        for (int i = 0; i < data.length; i += 4) {
            byte[] reply = link.transceive(new byte[]{(byte) WRITE, (byte) (first + i / 4), data[i], data[i + 1], data[i + 2], data[i + 3]});
            if (reply == null || reply.length != 1 || (reply[0] & 0x0F) != ACK) {
                throw new Ntag424.CardException("the card refused to be written", 0);
            }
        }
        if (!Arrays.equals(pages(first, data.length / 4), data)) {
            throw new IOException("the card did not store what was written");
        }
    }

    /** One page decides (F3). Never write it for another reason: if that breaks off, the token is gone. */
    @Override
    public void empty() throws IOException, Ntag424.CardException {
        write(MARKER, new byte[4]);
    }

    @Override
    public int team() {
        return mark[3] & 0xFF;
    }

    @Override
    public byte[] message() throws IOException {
        return mark == null ? new byte[0] : pages(MESSAGE, MESSAGE_PAGES);
    }

    @Override
    public boolean lostItsMark() {
        return Arrays.equals(mark, new byte[4]);
    }

    /** The length goes last: until then the card is empty. */
    @Override
    public void write(byte[] token) throws IOException, Ntag424.CardException {
        empty();
        write(BODY, Arrays.copyOf(token, 4 * BODY_PAGES));
        write(MARKER, new byte[]{(byte) token.length, 0, 0, 0});
    }

    /** Page 15 is written only while the card has no token (F7). */
    @Override
    public void show(int team, boolean carries) throws IOException, Ntag424.CardException {
        byte[] wanted = {'C', 'F', LAYOUT, (byte) team};
        if (!carries && !Arrays.equals(mark, wanted)) {
            write(GAME, wanted);
            mark = wanted;
        }
    }

    @Override
    public void showEmpty() {
        // The length is the public status as well.
    }
}
