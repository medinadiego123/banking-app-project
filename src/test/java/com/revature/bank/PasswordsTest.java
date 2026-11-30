package com.revature.bank;

import static org.junit.jupiter.api.Assertions.*;

import com.revature.bank.service.*;

import org.junit.jupiter.api.Test;

// Checks that salted hashes verify the right password and reject incorrect input.
class PasswordsTest {
    @Test
    void saltsAreUniqueAndPasswordsVerify() {
        char[] secret = TestSecrets.password().toCharArray();
        String a = Passwords.hash(secret), b = Passwords.hash(secret);
        assertNotEquals(a, b);
        assertTrue(Passwords.verify(secret, a));
        assertFalse(Passwords.verify("wrong-password".toCharArray(), a));
    }

    @Test
    void shortLongAndMalformedCredentialsAreRejected() {
        assertThrows(BankException.class, () -> Passwords.hash("short".toCharArray()));
        assertThrows(BankException.class, () -> Passwords.hash(new char[129]));
        assertFalse(Passwords.verify("password".toCharArray(), "malformed"));
        assertFalse(Passwords.verify("password".toCharArray(), "pbkdf2-sha256$1$AA==$AA=="));
    }
}
