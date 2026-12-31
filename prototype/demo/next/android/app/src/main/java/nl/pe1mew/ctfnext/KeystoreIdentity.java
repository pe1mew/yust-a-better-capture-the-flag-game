package nl.pe1mew.ctfnext;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.spec.ECGenParameterSpec;

/** Keeps the phone's key in Android's key storage: apps can use it, but nobody can copy it out. As in the demo app. */
final class KeystoreIdentity implements Keys.Identity {
    private static final String STORE = "AndroidKeyStore", NAME = "phone";
    private final KeyStore store;

    /** Makes the key on first use. */
    KeystoreIdentity() throws GeneralSecurityException, IOException {
        store = KeyStore.getInstance(STORE);
        store.load(null);
        if (!store.containsAlias(NAME)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
            generator.initialize(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).build());
            generator.generateKeyPair();
        }
    }

    @Override
    public byte[] publicKey() throws GeneralSecurityException {
        return Keys.bytes(store.getCertificate(NAME).getPublicKey());
    }

    @Override
    public byte[] sign(byte[] data) throws GeneralSecurityException {
        return Keys.sign((PrivateKey) store.getKey(NAME, null), data);
    }
}
