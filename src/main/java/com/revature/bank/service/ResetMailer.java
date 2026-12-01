package com.revature.bank.service;

import java.time.Duration;

@FunctionalInterface
public interface ResetMailer {
    void send(String recipient, String token, Duration lifetime);
}
