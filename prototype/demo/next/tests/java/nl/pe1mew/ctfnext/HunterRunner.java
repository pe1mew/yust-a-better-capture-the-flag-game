package nl.pe1mew.ctfnext;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Runs the hunter's code of the app on a computer. test_hunter.py gives the commands and plays the cards over a pipe.
 * A game is named by its file, so there can be several phones. Texts of codes are in hex. Answers are one line.
 */
public class HunterRunner {
    private static final Map<String, Player> players = new HashMap<>();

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
            } catch (Player.NotAllowed e) {
                answer = "refused " + e.meaning;
            } catch (Player.StorageException e) {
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
                GameCard card = p[2].equals("NTAG424") ? new Ntag424Card(link) : new Ntag21xCard(link);
                Taker.Taken taken = new Taker(players.get(p[1])).take(card, Ntag424.hex(p[3]), Long.parseLong(p[4]));
                return "ok " + (taken.again ? "again " : "done ") + describe(taken.token);
            default:
                return "error unknown command";
        }
    }

    private static String describe(Token token) {
        return token.team + " " + token.leader + " " + token.counter + " " + token.issued + " " + Ntag424.hex(token.uid);
    }

    private static String describe(Codes.Code code) {
        StringBuilder text = new StringBuilder(code.kind + " " + code.gameId() + " " + code.made + " " + code.team);
        if (code.kind != Codes.LEADER) {
            text.append(" " + code.leader + " " + code.start + " " + code.end + " " + Ntag424.hex(code.fileKey) + " "
                    + Ntag424.hex(code.handInKey) + " " + Ntag424.hex(code.animals) + " [" + code.link + "]");
            for (Map.Entry<Integer, byte[]> key : code.teamKeys.entrySet()) {
                text.append(" " + key.getKey() + ":" + Ntag424.hex(key.getValue()));
            }
        }
        return text.toString();
    }
}
