package com.revature.bank.service;

import java.security.*;
import java.util.*;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Salted PBKDF2-HMAC-SHA256, 600,000 iterations. No reversible passwords. */
public final class Passwords {
    private static final int ITERATIONS = 600_000;

    private Passwords() {}

    // Store a one-way password hash, never the original password.
    // A random salt makes two identical passwords produce different stored hashes.
    public static String hash(char[] password) {
        if (password == null || password.length < 12 || password.length > 128)
            throw new BankException("Password must contain 12 to 128 characters.");
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return "pbkdf2-sha256$"
                + ITERATIONS
                + "$"
                + Base64.getEncoder().encodeToString(salt)
                + "$"
                + Base64.getEncoder().encodeToString(derive(password, salt, ITERATIONS));
    }

    // Hash the entered password using the saved salt and settings, then compare the results.
    // There is no password-decryption step.
    public static boolean verify(char[] password, String encoded) {
        if (password == null || password.length > 128 || encoded == null) return false;
        try {
            String[] fields = encoded.split("\\$");
            if (fields.length != 4 || !fields[0].equals("pbkdf2-sha256")) return false;
            int rounds = Integer.parseInt(fields[1]);
            if (rounds < ITERATIONS || rounds > 2_000_000) return false;
            byte[] salt = Base64.getDecoder().decode(fields[2]),
                    expected = Base64.getDecoder().decode(fields[3]);
            if (salt.length != 16 || expected.length != 32) return false;
            return MessageDigest.isEqual(expected, derive(password, salt, rounds));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // PBKDF2 deliberately repeats hashing work, making large-scale password guessing harder.
    private static byte[] derive(char[] password, byte[] salt, int rounds) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, rounds, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Required password hashing algorithm unavailable.", e);
        } finally {
            spec.clearPassword();
        }
    }
}
