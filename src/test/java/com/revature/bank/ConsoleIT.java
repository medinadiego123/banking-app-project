package com.revature.bank;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.*;

import org.bson.Document;
import org.junit.jupiter.api.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Acceptance tests execute the packaged console with real databases and generated credentials. */
class ConsoleIT {
    String baseUrl, user, password, mongoUri, schema, aliceSecret, staffSecret;
    MongoClient mongo;

    static String setting(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    @BeforeEach
    void setup() throws Exception {
        baseUrl = setting("BANK_TEST_JDBC_URL", "jdbc:postgresql://banking-postgres:5432/banking");
        user = setting("BANK_TEST_DB_USER", "banking");
        password = setting("BANK_TEST_DB_PASSWORD", "");
        mongoUri =
                setting(
                        "BANK_TEST_MONGO_URI",
                        "mongodb://banking-mongo:27017/?serverSelectionTimeoutMS=3000");
        schema = "bank_console_" + UUID.randomUUID().toString().replace("-", "");
        aliceSecret = TestSecrets.password();
        staffSecret = TestSecrets.password();
        try (var c = DriverManager.getConnection(baseUrl, user, password);
                var s = c.createStatement()) {
            s.execute("CREATE SCHEMA " + schema);
        }
        mongo = MongoClients.create(mongoUri);
        assertTrue(run(List.of("--init-db"), List.of()).contains("initialized."));
        assertTrue(
                run(List.of("--seed-employee"), List.of("staff", "Staff Reviewer", staffSecret))
                        .contains("Employee created."));
    }

    @AfterEach
    void cleanup() throws Exception {
        if (mongo != null) {
            mongo.getDatabase(schema).drop();
            mongo.close();
        }
        if (schema != null)
            try (var c = DriverManager.getConnection(baseUrl, user, password);
                    var s = c.createStatement()) {
                s.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
    }

    String run(List<String> args, List<String> input) throws Exception {
        String executable =
                System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")
                        ? "java.exe"
                        : "java";
        List<String> command =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", executable)
                                        .toString(),
                                "-jar",
                                Path.of("target/banking-1.0.0.jar").toAbsolutePath().toString()));
        command.addAll(args);
        Path output = Files.createTempFile(Path.of("target"), "console-acceptance-", ".log");
        try {
            ProcessBuilder builder =
                    new ProcessBuilder(command)
                            .redirectErrorStream(true)
                            .redirectOutput(output.toFile());
            builder.environment()
                    .putAll(
                            Map.of(
                                    "BANK_JDBC_URL",
                                    baseUrl
                                            + (baseUrl.contains("?") ? "&" : "?")
                                            + "currentSchema="
                                            + schema,
                                    "BANK_DB_USER",
                                    user,
                                    "BANK_DB_PASSWORD",
                                    password,
                                    "BANK_MONGO_URI",
                                    mongoUri,
                                    "BANK_MONGO_DATABASE",
                                    schema));
            Process process = builder.start();
            try (var writer = process.outputWriter(StandardCharsets.UTF_8)) {
                for (String line : input) {
                    writer.write(line);
                    writer.newLine();
                }
            }
            if (!process.waitFor(40, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                fail("Console did not terminate after input/EOF.");
            }
            String text = Files.readString(output);
            assertEquals(0, process.exitValue(), text);
            assertFalse(text.contains(aliceSecret));
            assertFalse(text.contains(staffSecret));
            return text;
        } finally {
            Files.deleteIfExists(output);
        }
    }

    String sql(String query) throws Exception {
        try (var c = DriverManager.getConnection(baseUrl, user, password);
                var s = c.createStatement();
                var r = s.executeQuery(query)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    @Test
    void customerAndEmployeeConsoleStoriesWorkEndToEnd() throws Exception {
        String bobSecret = TestSecrets.password();
        String text =
                run(
                        List.of(),
                        List.of(
                                "1",
                                "alice",
                                "Alice Customer",
                                "alice@example.test",
                                aliceSecret,
                                "1",
                                "bob",
                                "Bob Customer",
                                "bob@example.test",
                                bobSecret,
                                "2",
                                "alice",
                                aliceSecret,
                                "3",
                                "CHECKING",
                                "7",
                                "1",
                                "100.00",
                                "3",
                                "SAVINGS",
                                "9",
                                "1",
                                "2",
                                "10.00",
                                "10",
                                "1",
                                "",
                                "",
                                "",
                                "0",
                                "2",
                                "bob",
                                bobSecret,
                                "3",
                                "SAVINGS",
                                "0",
                                "3",
                                "staff",
                                staffSecret,
                                "1",
                                "alice",
                                "2",
                                "1",
                                "3",
                                "1",
                                "5",
                                "1",
                                "3",
                                "20.00",
                                "Requested by Alice for customer payment",
                                "6",
                                "1",
                                "Investigating customer report",
                                "0",
                                "2",
                                "alice",
                                aliceSecret,
                                "5",
                                "1",
                                "8",
                                "1",
                                "1.00",
                                "0",
                                "3",
                                "staff",
                                staffSecret,
                                "7",
                                "1",
                                "Identity and request verified",
                                "8",
                                "1",
                                "Customer contacted and verified",
                                "",
                                "verified, customer-contact",
                                "9",
                                "1",
                                "",
                                "ANY",
                                "",
                                "",
                                "",
                                "12",
                                "1",
                                "",
                                "",
                                "",
                                "",
                                "0",
                                "2",
                                "alice",
                                aliceSecret,
                                "2",
                                "Alice Updated",
                                "updated@example.test",
                                "9",
                                "2",
                                "1",
                                "10.00",
                                "6",
                                "2",
                                "8",
                                "1",
                                "not-a-number",
                                "8",
                                "1",
                                "5.00",
                                "0",
                                "0"));
        assertAll(
                () -> assertTrue(text.contains("TRANSFER_OUT")),
                () -> assertTrue(text.contains("WIRE_OUT")),
                () -> assertTrue(text.contains("Contact the bank")),
                () -> assertTrue(text.contains("Invalid input")),
                () -> assertTrue(text.contains("Customer contacted and verified")),
                () -> assertTrue(text.contains("UNFREEZE")));
        assertEquals("75.00", sql("SELECT balance FROM " + schema + ".accounts WHERE id=1"));
        assertEquals("CLOSED", sql("SELECT status FROM " + schema + ".accounts WHERE id=2"));
        assertEquals("20.00", sql("SELECT balance FROM " + schema + ".accounts WHERE id=3"));
        assertEquals("8", sql("SELECT count(*) FROM " + schema + ".transactions"));
        assertEquals("Alice Updated", sql("SELECT name FROM " + schema + ".customers WHERE id=1"));
    }

    @Test
    void privateDraftCrudAndImmutablePublicationWorkFromConsole() throws Exception {
        run(
                List.of(),
                List.of(
                        "1",
                        "alice",
                        "Alice",
                        "alice@example.test",
                        aliceSecret,
                        "2",
                        "alice",
                        aliceSecret,
                        "3",
                        "CHECKING",
                        "0",
                        "3",
                        "staff",
                        staffSecret,
                        "14",
                        "1",
                        "Original private draft",
                        "",
                        "review",
                        "0",
                        "0"));
        var collection = mongo.getDatabase(schema).getCollection("account_notes");
        String draft = collection.find(new Document("state", "DRAFT")).first().getString("_id");
        String edit =
                run(
                        List.of(),
                        List.of(
                                "3",
                                "staff",
                                staffSecret,
                                "13",
                                "15",
                                draft,
                                "1",
                                "Revised private draft",
                                "",
                                "review",
                                "16",
                                draft,
                                "2",
                                "0",
                                "0"));
        assertTrue(edit.contains("Revised private draft"));
        Document published = collection.find(new Document("_id", draft)).first();
        assertEquals("PUBLISHED", published.getString("state"));
        assertEquals("Revised private draft", published.getString("text"));
        run(
                List.of(),
                List.of(
                        "3",
                        "staff",
                        staffSecret,
                        "14",
                        "1",
                        "Discard this draft",
                        "",
                        "general",
                        "0",
                        "0"));
        String discarded = collection.find(new Document("state", "DRAFT")).first().getString("_id");
        run(
                List.of(),
                List.of("3", "staff", staffSecret, "17", discarded, "1", "DELETE", "0", "0"));
        assertNull(collection.find(new Document("_id", discarded)).first());
        assertNotNull(collection.find(new Document("_id", draft)).first());
    }

    @Test
    void invalidInputAndEofExitCleanlyWithoutExposingCredentials() throws Exception {
        String text =
                run(List.of(), List.of("unexpected", "2", "missing", TestSecrets.password(), "2"));
        assertTrue(text.contains("Choose one of the listed options."));
        assertTrue(text.contains("Invalid username or password."));
        assertTrue(text.contains("Goodbye."));
    }

    @Test
    void mongoOutageWarnsConsoleEmployeeAndKeepsSqlWireCommitted() throws Exception {
        run(
                List.of(),
                List.of(
                        "1",
                        "alice",
                        "Alice",
                        "alice@example.test",
                        aliceSecret,
                        "2",
                        "alice",
                        aliceSecret,
                        "3",
                        "CHECKING",
                        "7",
                        "1",
                        "100.00",
                        "3",
                        "SAVINGS",
                        "0",
                        "0"));
        String reachable = mongoUri;
        String text;
        try {
            mongoUri = "mongodb://127.0.0.1:1/?serverSelectionTimeoutMS=3000";
            text =
                    run(
                            List.of(),
                            List.of(
                                    "3",
                                    "staff",
                                    staffSecret,
                                    "5",
                                    "1",
                                    "2",
                                    "10.00",
                                    "Customer Alice requested this wire",
                                    "0",
                                    "0"));
        } finally {
            mongoUri = reachable;
        }
        assertTrue(text.contains("WIRE_OUT"));
        assertTrue(text.contains("WARNING:"));
        assertTrue(text.contains("Do not repeat"));
        assertEquals("90.00", sql("SELECT balance FROM " + schema + ".accounts WHERE id=1"));
        assertEquals("10.00", sql("SELECT balance FROM " + schema + ".accounts WHERE id=2"));
        assertEquals(
                "2",
                sql(
                        "SELECT count(*) FROM "
                                + schema
                                + ".transactions WHERE type IN ('WIRE_IN','WIRE_OUT')"));
    }

    @Test
    void consoleCreatesNormalizedTagsSuggestsExistingTagsAndSearchesAcrossAccounts()
            throws Exception {
        String text =
                run(
                        List.of(),
                        List.of(
                                "1",
                                "alice",
                                "Alice",
                                "alice@example.test",
                                aliceSecret,
                                "2",
                                "alice",
                                aliceSecret,
                                "3",
                                "CHECKING",
                                "0",
                                "3",
                                "staff",
                                staffSecret,
                                "8",
                                "1",
                                "Customer called",
                                "",
                                " Customer Request ,customer-request, New Topic ",
                                "9",
                                "",
                                "new topic, Customer Request",
                                "ALL",
                                "",
                                "",
                                "",
                                "0",
                                "0"));
        assertTrue(text.contains("Suggested / existing tags:"), text);
        assertTrue(text.contains("customer-request"), text);
        assertTrue(text.contains("new-topic"), text);
        var saved = mongo.getDatabase(schema).getCollection("account_notes").find().first();
        assertNotNull(saved);
        assertEquals(List.of("customer-request", "new-topic"), saved.getList("tags", String.class));
        assertFalse(saved.containsKey("category"));
    }
}
