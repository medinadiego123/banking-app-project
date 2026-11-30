package com.revature.bank.config;

import com.revature.bank.service.BankException;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Environment overrides an optional, ignored local properties file. No connection defaults. */
public final class Settings {
    private final Properties values = new Properties();

    // Load optional local settings. Real application.properties files stay out of Git.
    public Settings(Path path) {
        if (Files.exists(path))
            try (var in = Files.newInputStream(path)) {
                values.load(in);
            } catch (IOException e) {
                throw new BankException("Cannot read configuration file.", e);
            }
    }

    // Prefer an environment variable, then the file. Report a missing required setting clearly.
    public String get(String property, String environment, boolean emptyAllowed) {
        String value = System.getenv(environment);
        if (value == null) value = values.getProperty(property);
        if (value == null || (!emptyAllowed && value.isBlank()))
            throw new BankException(
                    "Set " + environment + " or " + property + " in application.properties.");
        return value;
    }
}
