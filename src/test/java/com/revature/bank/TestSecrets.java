package com.revature.bank;

import java.security.SecureRandom;
import java.util.Base64;

/** Per-run test credentials; no usable fixture passwords are committed. */
final class TestSecrets {
    private TestSecrets() {}

    static String password() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } finally {
            java.util.Arrays.fill(bytes, (byte) 0);
        }
    }
}
