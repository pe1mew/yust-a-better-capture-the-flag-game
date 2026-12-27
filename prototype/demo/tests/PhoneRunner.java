import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import nl.pe1mew.ctfdemo.Capture;
import nl.pe1mew.ctfdemo.Ntag424;

/**
 * Runs the app's real card code on a PC. test_demo.py plays the card over a pipe.
 * In:  "tap masterKey publicKey team uid". Out: "apdu ..." (answered with hex or "cut"), "ok ...",
 * "refused ...", "again ..." or "error ...".
 */
public class PhoneRunner {
    static class MemoryStore implements Capture.Store {
        final Map<String, byte[]> pending = new HashMap<>();
        final Set<String> collected = new HashSet<>();

        public byte[] pending(String uid) { return pending.get(uid); }
        public void setPending(String uid, byte[] token) { pending.put(uid, token); }
        public boolean isCollected(String serial) { return collected.contains(serial); }
        public void collect(String serial, String uid) { collected.add(serial); pending.remove(uid); }
    }

    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        MemoryStore store = new MemoryStore();
        String line;
        while ((line = in.readLine()) != null) {
            String[] p = line.split(" ");
            if (p[0].equals("newphone")) {
                store = new MemoryStore();
                continue;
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
