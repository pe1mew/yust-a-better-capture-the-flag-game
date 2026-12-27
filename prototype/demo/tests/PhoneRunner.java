import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import nl.pe1mew.ctfdemo.Capture;
import nl.pe1mew.ctfdemo.HandIn;
import nl.pe1mew.ctfdemo.Ntag424;

/**
 * Runs the app's real card code on a PC. test_demo.py plays the card over a pipe.
 * In:  "tap masterKey publicKey team uid". Out: "apdu ..." (answered with hex or "cut"), "ok ...",
 * "refused ...", "again ..." or "error ...".
 * For the hand-in: "handin masterKey phoneId [private public]" prepares a message, "connect" starts a
 * connection, "chunk n" returns a part, and "receipt hex" delivers one: "more", "done ..." or "bad ...".
 */
public class PhoneRunner {
    static class MemoryStore implements Capture.Store {
        final Map<String, byte[]> pending = new HashMap<>();
        final Set<String> collected = new HashSet<>();
        final Map<String, byte[]> toHandIn = new java.util.TreeMap<>();

        public byte[] pending(String uid) { return pending.get(uid); }
        public void setPending(String uid, byte[] token) { pending.put(uid, token); }
        public boolean isCollected(String serial) { return collected.contains(serial); }
        public void collect(String serial, String uid, byte[] token) {
            collected.add(serial);
            toHandIn.put(serial, token);
            pending.remove(uid);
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
        HandIn handIn = null;
        HandIn.Receipt receipt = null;
        String line;
        while ((line = in.readLine()) != null) {
            String[] p = line.split(" ");
            if (p[0].equals("newphone")) {
                store = new MemoryStore();
                continue;
            }
            switch (p[0]) {
                case "token":
                    store.toHandIn.put(Capture.serial(Ntag424.hex(p[1])), Ntag424.hex(p[1]));
                    continue;
                case "handin":
                    java.util.List<byte[]> tokens = new java.util.ArrayList<>(store.toHandIn.values());
                    handIn = p.length > 3
                            ? new HandIn(Ntag424.hex(p[1]), Ntag424.hex(p[2]), tokens, keys(p[3], p[4]))
                            : new HandIn(Ntag424.hex(p[1]), Ntag424.hex(p[2]), tokens);
                    continue;
                case "count":
                    System.out.println(store.toHandIn.size());
                    continue;
                case "connect":
                    receipt = handIn.new Receipt();
                    continue;
                case "chunk":
                    System.out.println("=" + Ntag424.hex(handIn.chunk(Integer.parseInt(p[1]))));
                    continue;
                case "receipt":
                    try {
                        Map<String, Integer> results = receipt.add(Ntag424.hex(p[1]));
                        if (results != null) {
                            store.toHandIn.keySet().removeAll(results.keySet());
                        }
                        System.out.println(results == null ? "more" : "done " + results + " left " + store.toHandIn.size());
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
            String result;
            try {
                Capture capture = new Capture(Ntag424.hex(p[1]), Ntag424.hex(p[2]), Integer.parseInt(p[3]));
                result = "ok " + capture.run(link, Ntag424.hex(p[4]), store, s -> { }).replace('\n', ' ');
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
