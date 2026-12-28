package nl.pe1mew.ctfdemo;

import java.io.IOException;
import java.util.Arrays;

/**
 * The fallback card. It has no key: anyone can read, copy or erase its token. The signature on the token and
 * the Master's count still hold. See CONTRACT.md, section 7, for the layout and why the marker is special.
 */
public final class Ntag215Card implements GameCard {
    private static final int READ = 0x30, WRITE = 0xA2, ACK = 0x0A;
    private static final int CAPABILITY = 3, GAME = 63, MARKER = 64, BODY = 65, BODY_PAGES = 23;
    private final Ntag424.Link link;

    public Ntag215Card(Ntag424.Link link) {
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
    public CardStatus status() throws IOException {
        if ((read(CAPABILITY)[2] & 0xFF) != 0x3E) {
            return CardStatus.notAGameCard();
        }
        byte[] pages = read(GAME);
        if (pages[0] != 'C' || pages[1] != 'F' || pages[2] != 1 || pages[3] == 0) {
            return CardStatus.notAGameCard();
        }
        int length = pages[4] & 0xFF;
        return CardStatus.of(pages[3] & 0xFF, length == Capture.TOKEN_SIZE ? CardStatus.CARRIES
                : length == 0 || length == Capture.RECEIPT_SIZE ? CardStatus.EMPTY : 0);
    }

    @Override
    public String open(byte[] tokenFileKey, byte[] uid) {
        return "Fallback card";
    }

    @Override
    public byte[] contents() throws IOException {
        byte[] first = read(MARKER);
        byte[] result = new byte[1 + 4 * BODY_PAGES];
        result[0] = first[0];
        if (first[0] == 0) {
            return result;  // a write that broke off can leave zeros, and those count as empty
        }
        for (int page = 0; page < BODY_PAGES; page += 4) {
            byte[] part = read(BODY + page);
            System.arraycopy(part, 0, result, 1 + 4 * page, Math.min(16, 4 * (BODY_PAGES - page)));
        }
        return result;
    }

    /** One page decides. Never write it for another reason: if that breaks off, the token is gone. */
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
    public void markEmpty(CardStatus shown) {
        // The length is the public status as well.
    }
}
