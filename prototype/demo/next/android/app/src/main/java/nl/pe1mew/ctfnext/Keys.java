package nl.pe1mew.ctfnext;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Keys on the curve P-256, as the bytes that are in codes, messages and tokens: public 65 bytes, private 32, signatures 64. */
final class Keys {
    static final int PRIVATE_SIZE = 32, SIGNATURE_SIZE = 64;
    private static final String CURVE = "secp256r1", SIGNATURE = "SHA256withECDSA";

    /** The phone's own lasting key pair. */
    interface Identity {
        byte[] publicKey() throws GeneralSecurityException;

        byte[] sign(byte[] data) throws GeneralSecurityException;
    }

    private Keys() {
    }

    private static ECParameterSpec curve() throws GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec(CURVE));
        return parameters.getParameterSpec(ECParameterSpec.class);
    }

    /** Refuses a point that is not on the curve: with those, someone could find out our private key bit by bit. */
    static PublicKey publicKey(byte[] point) throws GeneralSecurityException {
        if (point.length != 65 || point[0] != 4) {
            throw new InvalidKeyException("not a key of 65 bytes");
        }
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(point, 1, 33)), y = new BigInteger(1, Arrays.copyOfRange(point, 33, 65));
        if (x.compareTo(Codes.P) >= 0 || y.compareTo(Codes.P) >= 0 || !y.multiply(y).mod(Codes.P).equals(Codes.ySquare(x))) {
            throw new InvalidKeyException("the key is not on the curve");
        }
        ECPoint w = new ECPoint(x, y);
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(w, curve()));
    }

    static PrivateKey privateKey(byte[] number) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger(1, number), curve()));
    }

    static KeyPair newPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec(CURVE));
        return generator.generateKeyPair();
    }

    static byte[] bytes(PublicKey key) {
        ECPoint w = ((ECPublicKey) key).getW();
        return Ntag424.join(new byte[]{4}, fixed(w.getAffineX().toByteArray()), fixed(w.getAffineY().toByteArray()));
    }

    static byte[] bytes(PrivateKey key) {
        return fixed(((ECPrivateKey) key).getS().toByteArray());
    }

    /** The short form that is in a code. */
    static byte[] small(byte[] point) {
        byte[] small = Arrays.copyOf(point, 33);
        small[0] = (byte) (2 + (point[64] & 1));
        return small;
    }

    static byte[] sign(PrivateKey key, byte[] data) throws GeneralSecurityException {
        Signature signature = Signature.getInstance(SIGNATURE);
        signature.initSign(key);
        signature.update(data);
        return raw(signature.sign());
    }

    static boolean verify(byte[] publicKey, byte[] signature, byte[] data) throws GeneralSecurityException {
        Signature check = Signature.getInstance(SIGNATURE);
        check.initVerify(publicKey(publicKey));
        check.update(data);
        try {
            return check.verify(der(signature));
        } catch (SignatureException e) {
            return false;  // not even the form of a signature
        }
    }

    /** Java can't calculate the public key from the private one, so this tries whether a signature fits. */
    static boolean belongTogether(byte[] privateKey, byte[] publicKey) throws GeneralSecurityException {
        BigInteger number = new BigInteger(1, privateKey);
        byte[] text = {1};
        return number.signum() > 0 && number.compareTo(curve().getOrder()) < 0
                && verify(publicKey, sign(privateKey(privateKey), text), text);
    }

    static byte[] hmac(byte[] key, byte[]... data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        for (byte[] part : data) {
            mac.update(part);
        }
        return mac.doFinal();
    }

    /** Java makes and wants signatures in DER form; ours are the two halves, of 32 bytes each. */
    static byte[] raw(byte[] der) {
        int first = 4, second = first + der[first - 1] + 2;
        return Ntag424.join(fixed(Arrays.copyOfRange(der, first, first + der[first - 1])),
                fixed(Arrays.copyOfRange(der, second, second + der[second - 1])));
    }

    private static byte[] der(byte[] signature) {
        byte[] r = new BigInteger(1, Arrays.copyOf(signature, 32)).toByteArray();
        byte[] s = new BigInteger(1, Arrays.copyOfRange(signature, 32, SIGNATURE_SIZE)).toByteArray();
        return Ntag424.join(new byte[]{0x30, (byte) (4 + r.length + s.length), 2, (byte) r.length}, r,
                new byte[]{2, (byte) s.length}, s);
    }

    /** A number in 32 bytes: Java can put a zero in front, or leave zeros out. */
    static byte[] fixed(byte[] number) {
        byte[] out = new byte[32];
        int length = Math.min(32, number.length);
        System.arraycopy(number, number.length - length, out, 32 - length, length);
        return out;
    }
}
