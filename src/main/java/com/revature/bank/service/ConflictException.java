package com.revature.bank.service;

/** A draft changed after it was read, so the employee must refresh before trying again. */
public final class ConflictException extends BankException {
    public ConflictException(String message) {
        super(message);
    }
}
