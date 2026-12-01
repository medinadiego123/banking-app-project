package com.revature.bank.config;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.*;
import com.revature.bank.dao.*;
import com.revature.bank.service.*;

import java.util.concurrent.TimeUnit;

/** Creates the service and database objects. Owns the shared MongoDB client and closes it on exit. */
public final class Application implements AutoCloseable {
    private final MongoClient client;
    private final JdbcBankingDao bank;
    private final MongoRecordsDao records;
    private final BankService service;
    private com.revature.bank.web.DemoData demoAccess;

    // Connect the parts: PostgreSQL DAO + MongoDB DAO -> shared business service.
    // Passing dependencies into the service also lets tests replace them with in-memory versions.
    public Application(Settings settings) {
        bank =
                new JdbcBankingDao(
                        settings.get("bank.jdbc.url", "BANK_JDBC_URL", false),
                        settings.get("bank.db.user", "BANK_DB_USER", false),
                        settings.get("bank.db.password", "BANK_DB_PASSWORD", true));
        String uri = settings.get("bank.mongo.uri", "BANK_MONGO_URI", false);
        String database = settings.get("bank.mongo.database", "BANK_MONGO_DATABASE", false);
        client =
                MongoClients.create(
                        MongoClientSettings.builder()
                                .applyConnectionString(new ConnectionString(uri))
                                .applyToClusterSettings(
                                        b -> b.serverSelectionTimeout(3, TimeUnit.SECONDS))
                                .applyToSocketSettings(
                                        b ->
                                                b.connectTimeout(3, TimeUnit.SECONDS)
                                                        .readTimeout(3, TimeUnit.SECONDS))
                                .build());
        records = new MongoRecordsDao(client.getDatabase(database));
        String mailpitUrl = System.getenv("BANK_MAILPIT_URL");
        ResetMailer mailer = mailpitUrl == null || mailpitUrl.isBlank() ? null
                : new MailpitResetMailer(mailpitUrl, resetOrigin());
        service = new BankService(bank, records, records, java.time.Clock.systemUTC(), mailer);
    }

    private static String resetOrigin() {
        String origin = System.getenv("BANK_PUBLIC_ORIGIN");
        if (origin != null && !origin.isBlank()) return origin;
        return System.getenv().getOrDefault("BANK_RESET_ORIGIN",
                "http://localhost:" + System.getenv().getOrDefault("BANK_HTTP_PORT", "8080"));
    }

    // The web and console interfaces both receive this same business service.
    public BankService service() {
        return service;
    }

    // Create demo access once per app instance, with a supplied or randomly generated credential.
    public synchronized com.revature.bank.web.DemoData seedDemo() {
        if (demoAccess == null) {
            String configured = System.getenv("BANK_DEMO_PASSWORD");
            char[] secret =
                    configured == null || configured.isEmpty()
                            ? com.revature.bank.web.DemoData.randomPassword()
                            : configured.toCharArray();
            demoAccess = com.revature.bank.web.DemoData.seed(bank, service, secret);
        }
        return demoAccess;
    }

    // Create the SQL tables and MongoDB indexes needed when setting up the application.
    public void initialize() {
        bank.initializeSchema();
        records.initializeIndexes();
    }

    /** Administrative bootstrap is a local CLI capability, never a customer menu operation. */
    public void seedEmployee(String username, char[] password, String name) {
        try {
            bank.createEmployee(
                    Validation.username(username),
                    Passwords.hash(password),
                    Validation.text(name, "Name", 100));
        } finally {
            if (password != null) java.util.Arrays.fill(password, '\0');
        }
    }

    @Override
    // Release the shared MongoDB client and clear demo credentials when the app stops.
    public void close() {
        if (demoAccess != null) demoAccess.close();
        client.close();
    }
}
