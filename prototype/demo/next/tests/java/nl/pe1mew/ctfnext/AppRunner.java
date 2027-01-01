package nl.pe1mew.ctfnext;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Runs the app's code for hunters and leaders on a computer. test_hunter.py and test_leader.py give the commands and play the cards over
 * a pipe.
 * A game is named by its file, so there can be several phones. Texts of codes are in hex. Answers are one line.
 */
public class AppRunner {
    private static final Map<String, Player> players = new HashMap<>();
    private static final Map<String, Leader> leaders = new HashMap<>();
    private static final List<HandIn> handIns = new ArrayList<>();
    private static final List<Parts> parts = new ArrayList<>();
    private static final List<Receiver.Connection> connections = new ArrayList<>();
    private static final List<Runnable> work = new ArrayList<>();
    private static Message message;

    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            String answer;
            try {
                answer = answer(line.split(" ", -1), in);
            } catch (Codes.CodeException e) {
                answer = "refused " + e.reason;
            } catch (Taker.Refused e) {
                answer = "refused " + e.reason;
            } catch (Message.Refusal e) {
                answer = "refusal " + e.reason;
            } catch (Parts.WrongPart e) {
                answer = e.unreadable ? "wrong unreadable" : "wrong";
            } catch (Player.NotAllowed e) {
                answer = "refused " + e.meaning;
            } catch (GameFile.StorageException e) {
                answer = "storage " + e.getMessage();
            } catch (IOException e) {
                answer = "again " + e.getMessage();
            } catch (Ntag424.CardException e) {
                answer = "card " + e.getMessage();
            } catch (Exception e) {
                answer = "error " + e;
            }
            System.out.println(answer);
        }
    }

    private static Codes.Code code(String hex, String now) throws Codes.CodeException {
        return Codes.read(new String(Ntag424.hex(hex), StandardCharsets.UTF_8), Long.parseLong(now));
    }

    private static String answer(String[] p, BufferedReader in) throws Exception {
        switch (p[0]) {
            case "code":  // now text
                return describe(code(p[2], p[1]));
            case "token":  // data team:key ...
                Map<Integer, byte[]> keys = new TreeMap<>();
                for (String key : Arrays.asList(p).subList(2, p.length)) {
                    keys.put(Integer.parseInt(key.split(":")[0]), Ntag424.hex(key.split(":")[1]));
                }
                Token token = Token.read(Ntag424.hex(p[1]), keys);
                return token == null ? "none" : describe(token);
            case "join":  // file now text
                players.put(p[1], Player.join(new File(p[1]), code(p[3], p[2])));
                return "ok";
            case "open":  // file
                players.put(p[1], Player.open(new File(p[1])));
                return "ok";
            case "scan":  // file now text confirmed
                return "ok " + players.get(p[1]).scan(code(p[3], p[2]), p[4].equals("yes"));
            case "leave":  // file other-file
                players.remove(p[1]).leave(new File(p[2]));
                return "ok";
            case "leavedamaged":  // file other-file
                Player.leaveDamaged(new File(p[1]), new File(p[2]));
                return "ok";
            case "counts":  // file
                return "ok " + players.get(p[1]).count() + " " + players.get(p[1]).halfTaken().size();
            case "tohandin": {  // file
                StringBuilder all = new StringBuilder("ok");
                for (byte[] each : players.get(p[1]).toHandIn()) {
                    all.append(' ').append(Ntag424.hex(each));
                }
                return all.toString();
            }
            case "handedin": {  // file key token ...
                List<byte[]> tokens = new ArrayList<>();
                for (String each : Arrays.asList(p).subList(3, p.length)) {
                    tokens.add(Ntag424.hex(each));
                }
                players.get(p[1]).handedIn(tokens, Ntag424.hex(p[2]));
                return "ok";
            }
            case "take":  // file kind uid now
                Taker.Taken taken = new Taker(players.get(p[1])).take(card(p[2], in), Ntag424.hex(p[3]), Long.parseLong(p[4]));
                return "ok " + (taken.again ? "again " : "done ") + describe(taken.token);

            // handing in, and parts
            case "handin":  // file phone-key phone-public; a leader if there is one in that file
                handIns.add(leaders.containsKey(p[1]) ? leaders.get(p[1]).handIn(phone(p[2], p[3]))
                        : players.get(p[1]).handIn(phone(p[2], p[3])));
                return "ok " + (handIns.size() - 1);
            case "next": {  // hand-in
                Message next = handIns.get(Integer.parseInt(p[1])).next();
                return next == null ? "ok" : "ok " + Ntag424.hex(next.bytes) + " " + Ntag424.hex(next.content);
            }
            case "accept":  // hand-in answer
                return "ok" + statuses(handIns.get(Integer.parseInt(p[1])).accept(Ntag424.hex(p[2])));
            case "finished":  // hand-in
                return "ok " + handIns.get(Integer.parseInt(p[1])).finished();
            case "cut":  // size data
                return "ok" + all(Parts.cut(Ntag424.hex(p[2]), Integer.parseInt(p[1])));
            case "connect":
                parts.add(new Parts());
                return "ok " + (parts.size() - 1);
            case "part": {  // connection data
                byte[] whole = parts.get(Integer.parseInt(p[1])).add(Ntag424.hex(p[2]));
                return whole == null ? "ok" : "ok " + Ntag424.hex(whole);
            }
            case "receive": {  // file size message
                Leader.Received received = leaders.get(p[1]).receive(Ntag424.hex(p[3]));
                return "ok " + received.reason + " " + (statuses(received.statuses) + " ").substring(1) + ";"
                        + all(received.parts(Integer.parseInt(p[2])));
            }
            case "atonce": {  // file message ...: each from a phone of its own
                Leader receiver = leaders.get(p[1]);
                Leader.Received[] received = new Leader.Received[p.length - 2];
                List<Thread> threads = new ArrayList<>();
                for (int i = 0; i < received.length; i++) {
                    int number = i;
                    threads.add(new Thread(() -> received[number] = receiver.receive(Ntag424.hex(p[number + 2]))));
                }
                for (Thread thread : threads) {
                    thread.start();
                }
                for (Thread thread : threads) {
                    thread.join();
                }
                StringBuilder results = new StringBuilder("ok");
                for (Leader.Received each : received) {
                    results.append(statuses(each.statuses)).append(" ;");
                }
                return results.toString();
            }
            case "addtokens": {  // file phone token ...
                List<byte[]> tokens = new ArrayList<>();
                for (String each : Arrays.asList(p).subList(3, p.length)) {
                    tokens.add(Ntag424.hex(each));
                }
                return "ok" + statuses(leaders.get(p[1]).add(tokens, Ntag424.hex(p[2])));
            }
            case "point":  // a public key
                return "ok " + Ntag424.hex(Keys.bytes(Keys.publicKey(Ntag424.hex(p[1]))));
            case "score":  // file
                return "ok " + leaders.get(p[1]).score();
            case "kind":  // file phone-key phone-public hunted
                message = leaders.get(p[1]).teamKind(p[4].equals("yes"), phone(p[2], p[3]));
                return "ok " + Ntag424.hex(message.bytes) + " " + Ntag424.hex(message.content);
            case "kindstored":  // plain answer
                return "ok " + Leader.isKindStored(Ntag424.hex(p[1]));

            // Bluetooth, without Bluetooth itself
            case "announce":  // kind team game score
                return "ok " + Announcement.uuid(Integer.parseInt(p[1]), Integer.parseInt(p[2]), p[3], Integer.parseInt(p[4]));
            case "filter": {  // kind team game before
                byte[][] filter = Announcement.filter(Integer.parseInt(p[1]), Integer.parseInt(p[2]), p[3], Integer.parseInt(p[4]));
                return "ok " + Ntag424.hex(filter[0]) + " " + Ntag424.hex(filter[1]) + " " + Announcement.teamAt(Integer.parseInt(p[4])) + " "
                        + Announcement.gameAt(Integer.parseInt(p[4]));
            }
            case "sender":  // file now packet: someone connects
                connections.add(new Receiver(leaders.get(p[1])::receive, work::add).new Connection(Long.parseLong(p[2])));
                connections.get(connections.size() - 1).packet(Integer.parseInt(p[3]));
                return "ok " + (connections.size() - 1);
            case "write":  // sender now part
                return "ok " + connections.get(Integer.parseInt(p[1])).write(Ntag424.hex(p[3]), Long.parseLong(p[2]));
            case "select":  // sender now part
                return "ok " + connections.get(Integer.parseInt(p[1])).select(Ntag424.hex(p[3]), Long.parseLong(p[2]));
            case "read":  // sender now
                return "ok " + Ntag424.hex(connections.get(Integer.parseInt(p[1])).read(Long.parseLong(p[2])));
            case "idle":  // sender now
                return "ok " + connections.get(Integer.parseInt(p[1])).isIdle(Long.parseLong(p[2]));
            case "work":  // checks and saves what came in
                for (Runnable each : work) {
                    each.run();
                }
                work.clear();
                return "ok";
            case "send": {  // hunter-file phone-key phone-public leader-file packet fault step broken [now text: a code that is scanned meanwhile]
                Link link = new Link(leaders.get(p[4]), Integer.parseInt(p[5]), Link.Fault.valueOf(p[6]), Integer.parseInt(p[7]),
                        Integer.parseInt(p[8]));
                link.meanwhile = () -> {
                    try {
                        players.get(p[1]).scan(code(p[10], p[9]), false);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                };
                Sender.Result sent = new Sender(link::open, link.clock).send(players.get(p[1]).handIn(phone(p[2], p[3])));
                return "ok " + sent.statuses[1] + " " + sent.statuses[2] + " " + sent.statuses[3] + " " + sent.finished + " " + sent.refusal
                        + " " + (sent.problem == null ? "none" : sent.problem.getClass().getSimpleName()) + " " + link.connections + " "
                        + link.closed + " " + link.steps + " " + link.clock.now;
            }

            case "cantread": {  // hunter-file phone-key phone-public leader-file broken: when the user hears that the receiver can't read it
                Link link = new Link(leaders.get(p[4]), 517, Link.Fault.BEFORE, 0, Integer.parseInt(p[5]));
                StringBuilder told = new StringBuilder();
                Sender sender = new Sender(link::open, link.clock);
                sender.cantRead = () -> told.append(' ').append(link.connections).append(' ').append(link.clock.now);
                boolean finished = sender.send(players.get(p[1]).handIn(phone(p[2], p[3]))).finished;
                return "ok " + finished + " " + link.connections + told;
            }

            // to the Game Master, with test_master.py as the radio
            case "visitjoin": {  // file code now phone-key phone-public hunted folder
                Visit visit = Visit.join(code(p[2], p[3]), p[6].equals("yes"), new File(p[1]), new File(p[7]));
                try {
                    return visited(visit.by(phone(p[4], p[5])), in) + " " + visit.refused() + " " + visit.gameId();
                } finally {
                    if (visit.leader() != null) {
                        leaders.put(p[1], visit.leader());
                    }
                }
            }
            case "visit":  // file phone-key phone-public tokens
                return visited(Visit.of(leaders.get(p[1]), p[4].equals("yes")).by(phone(p[2], p[3])), in);
            case "handover":  // player-file phone-key phone-public
                return visited(players.get(p[1]).handIn(phone(p[2], p[3])), in);
            case "setkind":  // file kind
                leaders.get(p[1]).setKind(Integer.parseInt(p[2]));
                return "ok";
            case "choosekind":  // file kind now
                return "ok " + leaders.get(p[1]).chooseKind(Integer.parseInt(p[2]), Long.parseLong(p[3]));
            case "leaderstate": {  // file
                Leader leader = leaders.get(p[1]);
                return "ok " + leader.kind() + " " + leader.kindTold() + " " + leader.replaced() + " " + leader.toHandIn() + " " + leader.score();
            }

            // for a leader
            case "ask":  // code now phone-key phone-public
                message = Message.join(code(p[1], p[2]), phone(p[3], p[4]));
                return "ok " + Ntag424.hex(message.bytes);
            case "message":  // receiver content phone-key phone-public message-key message-public
                message = new Message(Ntag424.hex(p[1]), Ntag424.hex(p[2]), phone(p[3], p[4]),
                        new KeyPair(Keys.publicKey(Ntag424.hex(p[6])), Keys.privateKey(Ntag424.hex(p[5]))));
                return "ok " + Ntag424.hex(message.bytes);
            case "answer":  // data
                return "ok " + Ntag424.hex(message.openAnswer(Ntag424.hex(p[1])));
            case "joined": {  // plain answer
                Joined joined = Joined.read(Ntag424.hex(p[1]));
                return joined == null ? "none" : describe(joined);
            }
            case "lead":  // file answer master-key folder
                leaders.put(p[1], Leader.join(new File(p[1]), Joined.read(Ntag424.hex(p[2])), Ntag424.hex(p[3]), new File(p[4])));
                return "ok";
            case "openleader":  // file
                leaders.put(p[1], Leader.open(new File(p[1])));
                return "ok";
            case "leaveleader":  // file folder
                leaders.remove(p[1]).leave(new File(p[2]));
                return "ok";
            case "leavedamagedleader":  // file folder now
                Leader.leaveDamaged(new File(p[1]), new File(p[2]), Long.parseLong(p[3]));
                return "ok";
            case "show":  // file role now
                return "ok " + leaders.get(p[1]).playerCode(Integer.parseInt(p[2]), Long.parseLong(p[3]));
            case "numbers": {  // file
                Leader leader = leaders.get(p[1]);
                return "ok " + leader.cards() + " " + leader.issued() + " " + leader.left() + " " + leader.unfinished().size();
            }
            case "add":  // file kind uid now confirmed
                return "ok " + new TeamCards(leaders.get(p[1])).add(card(p[2], in), Ntag424.hex(p[3]), Long.parseLong(p[4]),
                        p[5].equals("yes"));
            case "load":  // file kind uid now early
                new TeamCards(leaders.get(p[1])).load(card(p[2], in), Ntag424.hex(p[3]), Long.parseLong(p[4]), p[5].equals("yes"));
                return "ok";
            default:
                return "error unknown command";
        }
    }

    private static String visited(Sender.Work work, BufferedReader in) throws Exception {
        Link.Clock clock = new Link.Clock();
        Sender[] sender = new Sender[1];
        sender[0] = new Sender(() -> radio(in, clock, () -> sender[0].stop()), clock);
        Sender.Result sent = sender[0].send(work);
        return "ok " + sent.statuses[1] + " " + sent.statuses[2] + " " + sent.statuses[3] + " " + sent.finished + " " + sent.refusal + " "
                + (sent.problem == null ? "none" : sent.problem.getClass().getSimpleName()) + " " + clock.now;
    }

    private static Sender.Radio radio(BufferedReader in, Link.Clock clock, Runnable stop) {
        return new Sender.Radio() {
            private String step(String what) throws IOException {
                clock.now += 20;
                System.out.println("radio " + what);
                String reply = in.readLine();
                if (reply.equals("cut")) {
                    throw new IOException("cut");
                }
                if (reply.startsWith("stop ")) {  // the player presses Stop just after this step
                    stop.run();
                    return reply.substring(5);
                }
                return reply;
            }

            @Override
            public int connect() throws IOException {
                return Integer.parseInt(step("connect"));
            }

            @Override
            public void write(byte[] part) throws IOException {
                step("message " + Ntag424.hex(part));
            }

            @Override
            public void select(byte[] part) throws IOException {
                step("select " + Ntag424.hex(part));
            }

            @Override
            public byte[] read() throws IOException {
                return Ntag424.hex(step("read"));
            }

            @Override
            public void close() {
            }
        };
    }

    private static String statuses(int[] statuses) {
        StringBuilder text = new StringBuilder();
        for (int status : statuses) {
            text.append(' ').append(status);
        }
        return text.toString();
    }

    private static String all(List<byte[]> each) {
        StringBuilder text = new StringBuilder();
        for (byte[] one : each) {
            text.append(' ').append(Ntag424.hex(one));
        }
        return text.toString();
    }

    private static GameCard card(String kind, BufferedReader in) {
        Ntag424.Link link = apdu -> {
            System.out.println("apdu " + Ntag424.hex(apdu));
            String reply = in.readLine();
            if (reply.equals("security")) {
                throw new SecurityException("tag is out of date");
            }
            if (reply.equals("cut")) {
                throw new IOException("card lost");
            }
            return Ntag424.hex(reply);
        };
        return kind.equals("NTAG424") ? new Ntag424Card(link) : new Ntag21xCard(link);
    }

    private static Keys.Identity phone(String privateKey, String publicKey) {
        return new Keys.Identity() {
            @Override
            public byte[] publicKey() {
                return Ntag424.hex(publicKey);
            }

            @Override
            public byte[] sign(byte[] data) throws GeneralSecurityException {
                return Keys.sign(Keys.privateKey(Ntag424.hex(privateKey)), data);
            }
        };
    }

    private static String describe(Joined joined) {
        StringBuilder text = new StringBuilder(joined.team + " " + joined.leader + " " + joined.limit + " " + joined.start + " " + joined.end);
        for (byte[] each : new byte[][]{joined.fileKey, joined.joinKey, joined.teamKey, joined.animals, joined.link}) {
            text.append(' ').append(Ntag424.hex(each));
        }
        for (byte[] key : joined.teamKeys.values()) {
            text.append(' ').append(Ntag424.hex(key));
        }
        return text.toString();
    }

    private static String describe(Token token) {
        return token.team + " " + token.leader + " " + token.counter + " " + token.issued + " " + Ntag424.hex(token.uid);
    }

    private static String describe(Codes.Code code) {
        StringBuilder text = new StringBuilder(code.kind + " " + code.gameId() + " " + code.made + " " + code.team);
        if (code.kind == Codes.LEADER) {
            text.append(" " + Ntag424.hex(code.invite) + " " + Ntag424.hex(code.masterKey) + " " + code.teamKind);
        } else {
            text.append(" " + code.leader + " " + code.start + " " + code.end + " " + Ntag424.hex(code.fileKey) + " "
                    + Ntag424.hex(code.handInKey) + " " + Ntag424.hex(code.animals) + " [" + code.link + "]");
            for (Map.Entry<Integer, byte[]> key : code.teamKeys.entrySet()) {
                text.append(" " + key.getKey() + ":" + Ntag424.hex(key.getValue()));
            }
        }
        return text.toString();
    }
}
