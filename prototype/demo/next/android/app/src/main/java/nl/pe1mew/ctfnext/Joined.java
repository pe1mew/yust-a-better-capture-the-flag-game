package nl.pe1mew.ctfnext;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

/** The Game Master's answer to a new leader: all that a leader's phone needs. See PROTOCOL.md, section 4. */
public final class Joined {
    private static final int JOIN = 4, FIELDS = 95;
    private static final byte[] NOT_VALID = {JOIN, 2};

    final byte[] bytes, fileKey, joinKey, teamKey, animals, link;
    public final int team, leader;
    /** On the number of tokens; 0 is none. */
    public final int limit;
    public final long start, end;
    /** Public keys of all teams, also the own one. */
    final Map<Integer, byte[]> teamKeys = new TreeMap<>();

    /** Null if the invite was used by another phone, or replaced. The whole answer is checked: nothing may be left over or wrong. */
    static Joined read(byte[] plain) throws Codes.CodeException, GeneralSecurityException {
        return Arrays.equals(plain, NOT_VALID) ? null : new Joined(plain);
    }

    private Joined(byte[] plain) throws Codes.CodeException, GeneralSecurityException {
        Codes.need(plain.length >= FIELDS && plain[0] == JOIN && plain[1] == 1, "this is not an answer to a request to join");
        bytes = plain;
        ByteBuffer fields = ByteBuffer.wrap(plain, 2, plain.length - 2);
        team = fields.get() & 0xFF;
        leader = fields.get() & 0xFF;
        limit = fields.getShort() & 0xFFFF;
        start = Codes.unsigned(fields);
        end = Codes.unsigned(fields);
        fileKey = Codes.take(fields, Codes.FILE_KEY);
        joinKey = Codes.take(fields, 32);
        teamKey = Codes.take(fields, Keys.PRIVATE_SIZE);
        int teams = fields.get() & 0xFF;
        Codes.checkTeams(team, teams);
        Codes.need(fields.remaining() > teams + teams * Codes.SMALL_POINT, "the answer is not complete");
        animals = Codes.take(fields, teams);
        for (int each = 1; each <= teams; each++) {
            teamKeys.put(each, Codes.fullPoint(Codes.take(fields, Codes.SMALL_POINT)));
        }
        link = Codes.take(fields, fields.remaining());
        Codes.link(link);
        Codes.checkAnimals(animals);
        Codes.checkPeriod(start, end);
        Codes.need(Keys.belongTogether(teamKey, teamKeys.get(team)), "the team keys do not belong together");
    }
}
