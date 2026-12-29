import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import nl.pe1mew.ctfdemo.Capture;
import nl.pe1mew.ctfdemo.Exchange;
import nl.pe1mew.ctfdemo.GameCard;
import nl.pe1mew.ctfdemo.Identity;
import nl.pe1mew.ctfdemo.Ntag21xCard;
import nl.pe1mew.ctfdemo.Ntag424;
import nl.pe1mew.ctfdemo.Ntag424Card;
import nl.pe1mew.ctfdemo.TapGuard;

/**
 * Runs the app's real card code on a PC. test_demo.py plays the card over a pipe.
 * In:  "tap tokenFileKey publicKey team uid". Out: "apdu ..." (answered with hex or "cut"), "ok ...",
 * "refused ...", "again ..." or "error ...".
 * For the Master: "newphone" makes a new key, "join masterKey invite role" and "handin masterKey" prepare
 * a message, "connect" starts a connection, "chunk n" returns a part, and "answer hex" delivers one:
 * "more", "done ..." or "bad ...". "key", "grant [hex]" and "count" show or set what the phone has.
 */
public class PhoneRunner {
    static class MemoryStore implements Capture.Store {
        final Map<String, byte[]> pending = new HashMap<>();
        final Set<String> collected = new HashSet<>();
        final Map<String, byte[]> toHandIn = new java.util.TreeMap<>();

        public byte[] pending(String uid) { return pending.get(uid); }
        public void setPending(String uid, byte[] token) { pending.put(uid, token); }
        public void dropPending(String uid) { pending.remove(uid); }
        public boolean isCollected(String serial) { return collected.contains(serial); }
        public void collect(String serial, String uid, byte[] token) {
            collected.add(serial);
            toHandIn.put(serial, token);
            pending.remove(uid);
        }
    }

    static class MemoryIdentity implements Identity {
        private final java.security.KeyPair pair;

        MemoryIdentity() throws java.security.GeneralSecurityException {
            java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
            generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
            pair = generator.generateKeyPair();
        }

        public byte[] publicKey() {
            return Exchange.encode((java.security.interfaces.ECPublicKey) pair.getPublic());
        }

        public byte[] sign(byte[] data) throws java.security.GeneralSecurityException {
            java.security.Signature signature = java.security.Signature.getInstance("SHA256withECDSA");
            signature.initSign(pair.getPrivate());
            signature.update(data);
            return Exchange.rawSignature(signature.sign());
        }
    }

    private static java.security.KeyPair keys(String secret, String point) throws Exception {
        java.security.AlgorithmParameters curve = java.security.AlgorithmParameters.getInstance("EC");
        curve.init(new java.security.spec.ECGenParameterSpec("secp256r1"));
        java.security.spec.ECParameterSpec spec = curve.getParameterSpec(java.security.spec.ECParameterSpec.class);
        java.security.KeyFactory factory = java.security.KeyFactory.getInstance("EC");
        java.security.spec.ECPoint w = new java.security.spec.ECPoint(
                new java.math.BigInteger(point.substring(2, 66), 16), new java.math.BigInteger(point.substring(66), 16));
        return new java.security.KeyPair(factory.generatePublic(new java.security.spec.ECPublicKeySpec(w, spec)),
                factory.generatePrivate(new java.security.spec.ECPrivateKeySpec(new java.math.BigInteger(secret, 16), spec)));
    }

    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        MemoryStore store = new MemoryStore();
        MemoryIdentity phone = new MemoryIdentity();
        byte[] grant = null, content = null;
        int role = 0;
        java.util.List<byte[]> tokens = null;
        Exchange exchange = null;
        Exchange.Answer answer = null;
        String line;
        while ((line = in.readLine()) != null) {
            String[] p = line.split(" ");
            if (p[0].equals("newphone")) {
                store = new MemoryStore();
                phone = new MemoryIdentity();
                grant = null;
                continue;
            }
            switch (p[0]) {
                case "guard": {  // uid@found@lost for every time a card is found; prints which are new taps
                    TapGuard guard = new TapGuard();
                    StringBuilder taps = new StringBuilder();
                    for (int i = 1; i < p.length; i++) {
                        String[] found = p[i].split("@");
                        boolean held = guard.stillThere(found[0], Long.parseLong(found[1]));
                        taps.append(held ? "held " : "tap ");
                        guard.seen(found[0], Long.parseLong(found[2]));
                    }
                    System.out.println(taps.toString().trim());
                    continue;
                }
                case "token":
                    store.toHandIn.put(Capture.serial(Ntag424.hex(p[1])), Ntag424.hex(p[1]));
                    continue;
                case "join":
                    role = Integer.parseInt(p[3]);
                    content = Exchange.joinRequest(Ntag424.hex(p[2]), phone.publicKey());
                    exchange = new Exchange(Ntag424.hex(p[1]), content, phone);
                    continue;
                case "handin":
                    tokens = new java.util.ArrayList<>(store.toHandIn.values());
                    content = Exchange.handIn(grant, tokens);
                    exchange = new Exchange(Ntag424.hex(p[1]), content, phone);
                    continue;
                case "fixed":  // masterKey content signature secret point: rebuild a worked example
                    exchange = new Exchange(Ntag424.hex(p[1]), Ntag424.hex(p[2]), new Identity() {
                        public byte[] publicKey() { return null; }
                        public byte[] sign(byte[] data) { return Ntag424.hex(p[3]); }
                    }, keys(p[4], p[5]));
                    continue;
                case "pending":  // uid token: as if an earlier tap broke off before the card was emptied
                    store.setPending(p[1], Ntag424.hex(p[2]));
                    continue;
                case "content":
                    System.out.println("=" + Ntag424.hex(content));
                    continue;
                case "key":
                    System.out.println(Ntag424.hex(phone.publicKey()));
                    continue;
                case "grant":
                    if (p.length > 1) {
                        grant = Ntag424.hex(p[1]);
                    }
                    System.out.println(grant == null ? "none" : Ntag424.hex(grant));
                    continue;
                case "count":
                    System.out.println(store.toHandIn.size());
                    continue;
                case "connect":
                    answer = exchange.new Answer();
                    continue;
                case "chunk":
                    System.out.println("=" + Ntag424.hex(exchange.chunk(Integer.parseInt(p[1]))));
                    continue;
                case "answer":
                    try {
                        byte[] part = Ntag424.hex(p[1]);
                        if (Exchange.plainRefusal(part) != 0) {
                            System.out.println("notice " + Exchange.plainRefusal(part));
                            continue;
                        }
                        byte[] plain = answer.add(part);
                        if (plain == null) {
                            System.out.println("more");
                        } else if (Exchange.refusal(plain) != 0) {
                            System.out.println("done refusal " + Exchange.refusal(plain));
                        } else if (plain[0] == 3) {
                            Exchange.Joined joined = Exchange.readJoined(plain, phone.publicKey(), role);
                            grant = joined == null ? null : joined.grant;
                            System.out.println(joined == null ? "done refused"
                                    : "done joined " + Ntag424.hex(joined.tokenFileKey));
                        } else {
                            Map<String, Integer> results = Exchange.readReceipt(plain, tokens);
                            store.toHandIn.keySet().removeAll(results.keySet());
                            System.out.println("done " + results);
                        }
                    } catch (java.security.GeneralSecurityException e) {
                        System.out.println("bad " + e.getMessage());
                    }
                    continue;
                default:
            }
            Ntag424.Link link = apdu -> {
                System.out.println("apdu " + Ntag424.hex(apdu));
                String reply = in.readLine();
                if (reply.equals("cut")) {
                    throw new IOException("card lost");
                }
                return Ntag424.hex(reply);
            };
            // "tap21x" and "check21x" do the same with an NTAG213, 215 or 216.
            GameCard card = p[0].endsWith("21x") ? new Ntag21xCard(link) : new Ntag424Card(link);
            if (p[0].startsWith("check")) {
                try {
                    System.out.println(card.status().describe());
                } catch (IOException e) {
                    System.out.println("again");
                }
                continue;
            }
            String result;
            try {
                Capture capture = new Capture(Ntag424.hex(p[1]), Ntag424.hex(p[2]), Integer.parseInt(p[3]));
                result = "ok " + capture.run(card, Ntag424.hex(p[4]), store, s -> { }).replace('\n', ' ');
            } catch (Capture.Refused e) {
                result = "refused " + e.getMessage();
            } catch (IOException e) {
                result = "again " + e.getMessage();
            } catch (Exception e) {
                result = "error " + e;
            }
            System.out.println(result + " | collected " + store.collected.size());
        }
    }
}
