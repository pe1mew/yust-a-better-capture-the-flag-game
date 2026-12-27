package nl.pe1mew.ctfdemo;

import java.security.GeneralSecurityException;

/** The phone's own lasting P-256 key pair. A grant is worthless without it. */
public interface Identity {
    /** 65 bytes, starting with 04. */
    byte[] publicKey() throws GeneralSecurityException;

    /** ECDSA with SHA-256, as r and s of 32 bytes each. */
    byte[] sign(byte[] data) throws GeneralSecurityException;
}
