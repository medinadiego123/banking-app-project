package com.revature.bank.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.revature.bank.service.ResetMailer;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.List;
import java.util.Map;

final class MailpitResetMailer implements ResetMailer {
    private final URI endpoint;
    private final String origin;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).build();

    MailpitResetMailer(String inbox, String origin) {
        endpoint = URI.create(inbox).resolve("/api/v1/send");
        var address = URI.create(origin);
        if (!List.of("http", "https").contains(address.getScheme()) || address.getHost() == null
                || address.getUserInfo() != null || address.getQuery() != null
                || address.getFragment() != null || !List.of("", "/").contains(address.getPath()))
            throw new IllegalArgumentException("Configure a valid password reset origin.");
        this.origin = origin.replaceFirst("/$", "");
    }

    @Override
    public void send(String recipient, String token, Duration lifetime) {
        String link = origin + "/#reset-password=" + token;
        try {
            var payload = Map.of(
                    "From", Map.of("Email", "support@banking.test"),
                    "To", List.of(Map.of("Email", recipient)),
                    "Subject", "Reset your Revature Banking password",
                    "Text", "Set a new password within " + lifetime.toMinutes() + " minutes:\n\n"
                            + link + "\n\nIf you did not request this, you can ignore this message.");
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                    .build();
            client.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                    .whenComplete((response, error) -> {
                        if (error != null || response.statusCode() / 100 != 2) deliveryFailed();
                    });
        } catch (IOException e) {
            deliveryFailed();
        }
    }

    private static void deliveryFailed() {
        System.err.println("Password reset email could not be delivered to Mailpit.");
    }
}
