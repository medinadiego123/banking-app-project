package com.revature.bank.service;

/**
 * Safe, user-facing failure. Driver details are retained as a cause, never shown as credentials.
 */
public class BankException extends RuntimeException {
    public BankException(String message) {
        super(message);
    }

    public BankException(String message, Throwable cause) {
        super(message, cause);
    }
}
