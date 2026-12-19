package com.tricore.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    @Test
    void roundTripVerifies() {
        String hash = PasswordHasher.hash("Correct-Horse-42!");
        assertTrue(PasswordHasher.verify("Correct-Horse-42!", hash));
    }

    @Test
    void wrongPasswordFails() {
        String hash = PasswordHasher.hash("secret");
        assertFalse(PasswordHasher.verify("Secret", hash)); // case-sensitive
        assertFalse(PasswordHasher.verify("wrong", hash));
    }

    @Test
    void saltMakesHashesUnique() {
        assertNotEquals(PasswordHasher.hash("same"), PasswordHasher.hash("same"));
    }

    @Test
    void malformedOrNullStoredHashIsRejected() {
        assertFalse(PasswordHasher.verify("x", null));
        assertFalse(PasswordHasher.verify("x", ""));
        assertFalse(PasswordHasher.verify("x", "not-a-hash"));
        assertFalse(PasswordHasher.verify("x", "bcrypt$1$aa$bb")); // wrong scheme
        assertFalse(PasswordHasher.verify("x", "pbkdf2$notanumber$aa$bb"));
    }

    @Test
    void storedFormatIsPbkdf2() {
        assertTrue(PasswordHasher.hash("p").startsWith("pbkdf2$210000$"));
    }
}
