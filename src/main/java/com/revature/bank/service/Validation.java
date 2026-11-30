package com.revature.bank.service;

import java.math.*;
import java.time.Instant;
import java.util.*;

public final class Validation {
    private Validation() {}

    // Required short text: reject blanks, excessive length, and terminal control characters.
    public static String text(String value, String label, int max) {
        if (value == null
                || value.isBlank()
                || value.strip().length() > max
                || value.chars().anyMatch(Character::isISOControl))
            throw new BankException(label + " must contain 1 to " + max + " printable characters.");
        return value.strip();
    }

    /** Free-form notes/reasons permit paragraphs and tabs, but never terminal control escapes. */
    public static String note(String value, String label) {
        if (value == null) throw new BankException(label + " is required.");
        String normalized = value.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (normalized.isBlank()
                || normalized.length() > 4000
                || normalized
                        .chars()
                        .anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t'))
            throw new BankException(
                    label + " must contain 1 to 4000 characters without unsafe control codes.");
        return normalized;
    }

    /** One shared format for stored tags and search terms; blank entries are errors. */
    public static List<String> tags(List<String> values, boolean required) {
        if (values == null || (required && values.isEmpty()))
            throw new BankException("Enter at least one tag.");
        if (values.size() > 10) throw new BankException("Use at most 10 tags.");
        // A set removes duplicates; LinkedHashSet keeps the order the employee entered.
        Set<String> clean = new LinkedHashSet<>();
        for (String value : values) {
            // For example: " Customer Request " becomes "customer-request".
            String tag = text(value, "Tag", 80).toLowerCase(Locale.ROOT).replaceAll("\\s+", "-");
            if (!tag.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || tag.length() > 40)
                throw new BankException(
                        "Tags must be 1 to 40 characters: letters/digits separated by spaces or"
                                + " hyphens.");
            clean.add(tag);
        }
        return List.copyOf(clean);
    }

    public static String username(String value) {
        String result = text(value, "Username", 50).toLowerCase(Locale.ROOT);
        if (!result.matches("[a-z0-9_.-]{3,50}"))
            throw new BankException(
                    "Username must contain 3 to 50 letters, digits, dots, underscores or hyphens.");
        return result;
    }

    public static String email(String value) {
        String result = text(value, "Email", 254).toLowerCase(Locale.ROOT);
        if (!result.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
            throw new BankException("Enter a valid email address.");
        return result;
    }

    // Require positive supported amounts and at most two decimal places. Never round silently.
    public static BigDecimal amount(BigDecimal value) {
        if (value == null
                || value.signum() <= 0
                || value.compareTo(new BigDecimal("99999999999999999.99")) > 0)
            throw new BankException(
                    "Amount must be positive and within the supported money range.");
        try {
            return value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BankException("Use at most two decimal places.");
        }
    }

    // Optional date bounds are allowed, but the start cannot be after the end.
    public static void dates(Instant from, Instant to) {
        if (from != null && to != null && from.isAfter(to))
            throw new BankException("Start date must be on or before end date.");
    }

    public static long id(long value) {
        if (value <= 0) throw new BankException("ID must be positive.");
        return value;
    }

    public static <T> T required(T value, String label) {
        if (value == null) throw new BankException(label + " is required.");
        return value;
    }
}
