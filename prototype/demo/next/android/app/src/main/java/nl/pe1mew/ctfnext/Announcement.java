package nl.pe1mew.ctfnext;

import java.nio.ByteBuffer;
import java.util.UUID;

/** What a phone tells everyone nearby over Bluetooth, inside a UUID. Not signed: it only helps to find the right phone. PROTOCOL.md, section 3. */
final class Announcement {
    static final int MASTER_JOIN = 1, MASTER_RECEIVES = 2, LEADER_RECEIVES = 3, RECEIVER_SCORE = 4, LEADER_SHOWS_CODE = 5;
    static final int NOT_TOLD = 0xFFFF;
    private static final long START = 0x7c9e00105a1d4c3bL;
    /** Android compares a filter with this many bytes of an announcement. */
    private static final int WHOLE = 62;
    private static final int UUID_LIST = 7, GAME_ID = 4;

    private Announcement() {
    }

    /** team: 0 for the Game Master. score: NOT_TOLD, or the tokens received by a leader or receiver. */
    static UUID uuid(int kind, int team, String gameId, int score) {
        int told = score == NOT_TOLD ? NOT_TOLD : Math.min(score, NOT_TOLD - 1);
        return new UUID(START, ByteBuffer.allocate(8).put((byte) kind).put((byte) team).put(Ntag424.hex(gameId)).putShort((short) told).getLong(0));
    }

    /**
     * What Android must look for: {bytes, mask} of a whole announcement of this kind, whatever its score. before: how many bytes the phone
     * announces before the UUID. A filter on the UUID itself never matches on Android 10.
     */
    static byte[][] filter(int kind, int team, String gameId, int before) {
        byte[] value = new byte[WHOLE], mask = new byte[WHOLE];
        UUID uuid = uuid(kind, team, gameId, NOT_TOLD);
        byte[] bytes = ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array();
        value[before] = 17;  // length
        value[before + 1] = UUID_LIST;
        mask[before] = mask[before + 1] = -1;
        for (int i = 2; i < 16; i++) {  // backwards in the announcement, so the score comes first
            value[before + 2 + i] = bytes[15 - i];
            mask[before + 2 + i] = -1;
        }
        return new byte[][]{value, mask};
    }

    /** Where filter() has the game ID, backwards. */
    static int gameAt(int before) {
        return before + 2 + 2;
    }

    /** Where filter() has the team. */
    static int teamAt(int before) {
        return gameAt(before) + GAME_ID;
    }
}
