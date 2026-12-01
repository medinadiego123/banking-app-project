package com.revature.bank;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.mongodb.client.*;
import com.revature.bank.dao.*;
import com.revature.bank.model.Models.*;
import com.revature.bank.service.*;
import com.revature.bank.service.BankService.Session;

import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Opt-in real database tests; every test creates and drops its own schema and Mongo database. */
class PersistenceIT {
    static final String PASSWORD = TestSecrets.password();
    static final String HASH = Passwords.hash(PASSWORD.toCharArray());
    String baseUrl, user, password, schema;
    JdbcBankingDao bank;
    MongoClient mongo;
    MongoRecordsDao records;
    BankService service;
    long alice, bob, staff, source, target;
    Session customer, employee;

    static String setting(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    @BeforeEach
    void setup() throws Exception {
        System.setProperty("org.slf4j.simpleLogger.log.org.mongodb.driver", "error");
        baseUrl = setting("BANK_TEST_JDBC_URL", "jdbc:postgresql://banking-postgres:5432/banking");
        user = setting("BANK_TEST_DB_USER", "banking");
        password = setting("BANK_TEST_DB_PASSWORD", "");
        schema = "bank_it_" + UUID.randomUUID().toString().replace("-", "");
        try (var c = DriverManager.getConnection(baseUrl, user, password);
                var s = c.createStatement()) {
            s.execute("CREATE SCHEMA " + schema);
        }
        bank =
                new JdbcBankingDao(
                        baseUrl + (baseUrl.contains("?") ? "&" : "?") + "currentSchema=" + schema,
                        user,
                        password);
        bank.initializeSchema();
        mongo =
                MongoClients.create(
                        setting(
                                "BANK_TEST_MONGO_URI",
                                "mongodb://banking-mongo:27017/?serverSelectionTimeoutMS=3000"));
        records = new MongoRecordsDao(mongo.getDatabase(schema));
        records.initializeIndexes();
        alice = bank.createCustomer("alice", HASH, "Alice", "alice@example.test").id();
        bob = bank.createCustomer("bob", HASH, "Bob", "bob@example.test").id();
        staff = bank.createEmployee("staff", HASH, "Staff").id();
        source = bank.openAccount(alice, AccountType.CHECKING).id();
        target = bank.openAccount(bob, AccountType.SAVINGS).id();
        bank.move(source, null, new BigDecimal("100.00"), TransactionType.DEPOSIT, alice, null);
        service = new BankService(bank, records, records);
        customer = service.login(Role.CUSTOMER, "alice", PASSWORD.toCharArray());
        employee = service.login(Role.EMPLOYEE, "staff", PASSWORD.toCharArray());
    }

    @AfterEach
    void cleanup() throws Exception {
        if (mongo != null) {
            mongo.getDatabase(schema).drop();
            mongo.close();
        }
        if (baseUrl != null && schema != null)
            try (var c = DriverManager.getConnection(baseUrl, user, password);
                    var s = c.createStatement()) {
                s.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
    }

    BigDecimal balance(long id) {
        return bank.account(id).orElseThrow().balance();
    }

    @Test
    void jdbcCrudConstraintsAndPreparedQueries() {
        assertEquals("Alice", service.profile(customer).name());
        assertEquals(
                "New Alice",
                service.updateProfile(customer, "New Alice", "new@example.test").name());
        assertThrows(
                BankException.class,
                () -> bank.createCustomer("alice", HASH, "Duplicate", "other@example.test"));
        assertThrows(
                BankException.class, () -> bank.updateCustomer(alice, "Alice", "bob@example.test"));
        assertTrue(bank.searchCustomers("' OR 1=1 --").isEmpty());
        assertTrue(bank.searchCustomers("%").isEmpty());
        assertEquals(1, bank.searchCustomers("New Alice").size());
        long empty = service.openAccount(customer, AccountType.SAVINGS).id();
        assertEquals(Status.CLOSED, service.closeAccount(customer, empty).status());
        bank.initializeSchema();
        assertEquals(new BigDecimal("100.00"), balance(source));
    }

    @Test
    void ticketsArePrivateAndEmployeesCanReplyCloseAndReopen() {
        var other = service.login(Role.CUSTOMER, "bob", PASSWORD.toCharArray());
        var ticket = service.createTicket(customer, "Account question", "How can I find my history?");
        assertEquals(TicketStatus.OPEN, ticket.status());
        assertEquals(List.of(ticket), service.tickets(customer));
        assertEquals(List.of(ticket), service.tickets(employee));
        assertTrue(service.tickets(other).isEmpty());
        assertThrows(BankException.class, () -> service.ticket(other, ticket.id()));
        assertThrows(BankException.class, () -> service.createTicket(employee, "Subject", "Message"));
        assertThrows(BankException.class, () -> service.replyToTicket(other, ticket.id(), "Reply"));
        assertThrows(BankException.class, () -> service.setTicketStatus(customer, ticket.id(), TicketStatus.CLOSED));

        var reply = service.replyToTicket(employee, ticket.id(), "Go to Transactions.");
        service.setTicketStatus(employee, ticket.id(), TicketStatus.CLOSED);
        var thread = service.ticket(customer, ticket.id());
        assertEquals(TicketStatus.CLOSED, thread.ticket().status());
        assertEquals("How can I find my history?", thread.message());
        assertEquals(staff, reply.employeeId());
        assertEquals(List.of(reply), thread.replies());
        assertThrows(BankException.class, () -> service.replyToTicket(employee, ticket.id(), "Another reply"));
        service.setTicketStatus(employee, ticket.id(), TicketStatus.OPEN);
        service.replyToTicket(employee, ticket.id(), "Let us know if you need more help.");
        assertEquals(2, service.ticket(customer, ticket.id()).replies().size());
    }

    @Test
    void recoveryExpiresAndRevokesLinksAndSessions() throws Exception {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(now);
        var deliveries = new ArrayList<String>();
        var recovery = new BankService(bank, records, records, clock, (email, token, lifetime) -> {
            assertEquals("alice@example.test", email);
            assertEquals(Duration.ofMinutes(30), lifetime);
            deliveries.add(token);
        });
        var session = recovery.login(Role.CUSTOMER, "alice", PASSWORD.toCharArray());
        var otherSession = recovery.login(Role.CUSTOMER, "alice", PASSWORD.toCharArray());
        var staffSession = recovery.login(Role.EMPLOYEE, "staff", PASSWORD.toCharArray());
        String replacement = TestSecrets.password();
        String finalPassword = TestSecrets.password();
        assertThrows(BankException.class, () -> recovery.changePassword(staffSession,
                PASSWORD.toCharArray(), replacement.toCharArray()));
        assertThrows(BankException.class, () -> recovery.changePassword(session,
                replacement.toCharArray(), finalPassword.toCharArray()));

        recovery.requestPasswordReset("missing@example.test");
        assertTrue(deliveries.isEmpty());
        recovery.requestPasswordReset("ALICE@example.test");
        when(clock.instant()).thenReturn(now.plus(Duration.ofMinutes(30)));
        assertThrows(BankException.class, () -> recovery.resetPassword(deliveries.getFirst(), replacement.toCharArray()));

        recovery.requestPasswordReset("alice@example.test");
        recovery.updateProfile(session, "Alice", "changed@example.test");
        assertThrows(BankException.class, () -> recovery.resetPassword(deliveries.getLast(), replacement.toCharArray()));
        recovery.updateProfile(session, "Alice", "alice@example.test");
        recovery.requestPasswordReset("alice@example.test");
        recovery.changePassword(session, PASSWORD.toCharArray(), replacement.toCharArray());
        assertFalse(recovery.isAuthenticated(session));
        assertFalse(recovery.isAuthenticated(otherSession));
        assertTrue(recovery.isAuthenticated(staffSession));
        assertThrows(BankException.class, () -> recovery.resetPassword(deliveries.getLast(), finalPassword.toCharArray()));
        var afterChange = recovery.login(Role.CUSTOMER, "alice", replacement.toCharArray());

        recovery.requestPasswordReset("alice@example.test");
        String superseded = deliveries.getLast();
        recovery.requestPasswordReset("alice@example.test");
        assertThrows(BankException.class, () -> recovery.resetPassword(superseded, finalPassword.toCharArray()));
        String token = deliveries.getLast();
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> redeem = () -> {
                try {
                    recovery.resetPassword(token, finalPassword.toCharArray());
                    return true;
                } catch (BankException e) {
                    assertEquals("This reset link is invalid or expired. Request a new one.", e.getMessage());
                    return false;
                }
            };
            var results = executor.invokeAll(List.of(redeem, redeem));
            assertNotEquals(results.getFirst().get(), results.getLast().get());
        }
        assertFalse(recovery.isAuthenticated(afterChange));
        assertThrows(BankException.class, () -> recovery.login(Role.CUSTOMER, "alice", replacement.toCharArray()));
        assertTrue(recovery.isAuthenticated(recovery.login(Role.CUSTOMER, "alice", finalPassword.toCharArray())));
    }

    @Test
    void transferLedgerHasMatchingOperationAndResultingBalances() {
        var result = service.transfer(customer, source, target, new BigDecimal("35.25"));
        assertEquals(new BigDecimal("64.75"), balance(source));
        assertEquals(new BigDecimal("35.25"), balance(target));
        assertEquals(result.getFirst().operationId(), result.getLast().operationId());
        assertEquals(TransactionType.TRANSFER_IN, result.getLast().type());
        assertEquals(new BigDecimal("64.75"), result.getFirst().resultingBalance());
        assertEquals(
                1,
                bank.history(
                                source,
                                new TransactionFilter(TransactionType.TRANSFER_OUT, null, null))
                        .size());
        assertTrue(
                bank.history(
                                source,
                                new TransactionFilter(null, Instant.now().plusSeconds(60), null))
                        .isEmpty());
    }

    @Test
    void wirePersistsEmployeeReferenceNoteAndBothAccountLogs() {
        var wire =
                service.wire(
                        employee, source, target, new BigDecimal("10.00"), "Alice requested wire");
        assertTrue(wire.warnings().isEmpty());
        assertEquals(staff, wire.value().getFirst().initiatedByEmployeeId());
        var found =
                records.notes(
                        source,
                        new NoteFilter(List.of("wire-transfer"), TagMatch.ANY, staff, null, null));
        assertEquals(1, found.size());
        assertEquals(wire.value().getFirst().id(), found.getFirst().transactionId());
        assertEquals(
                1,
                records.logs(source, new LogFilter(staff, Action.WIRE_TRANSFER, null, null))
                        .size());
        assertEquals(
                1,
                records.logs(target, new LogFilter(staff, Action.WIRE_TRANSFER, null, null))
                        .size());
    }

    @Test
    void mongoFiltersImmutableFlagsResolutionsAndIndexes() {
        var flag =
                service.addNote(
                                employee,
                                source,
                                "Investigate",
                                null,
                                List.of("review", "suspicious-activity"))
                        .value();
        var general =
                service.addNote(employee, source, "Contacted customer", null, List.of("general"))
                        .value();
        assertEquals(List.of(source), service.openFlags(employee).value());
        assertEquals(
                1,
                records.notes(
                                source,
                                new NoteFilter(
                                        List.of("suspicious-activity"),
                                        TagMatch.ANY,
                                        staff,
                                        null,
                                        null))
                        .size());
        assertTrue(
                records.notes(
                                source,
                                new NoteFilter(List.of(), TagMatch.ANY, staff + 999, null, null))
                        .isEmpty());
        assertTrue(
                records.notes(
                                source,
                                new NoteFilter(
                                        List.of(),
                                        TagMatch.ANY,
                                        null,
                                        Instant.now().plusSeconds(60),
                                        null))
                        .isEmpty());
        var found =
                records.notes(source, new NoteFilter(List.of(), TagMatch.ANY, null, null, null));
        assertFalse(found.get(0).createdAt().isBefore(found.get(1).createdAt()));
        service.resolveFlag(employee, flag.id(), "Reviewed legitimate customer activity");
        assertTrue(service.openFlags(employee).value().isEmpty());
        assertThrows(
                BankException.class,
                () -> service.resolveFlag(employee, flag.id(), "Duplicate resolution"));
        assertEquals(flag.text(), records.note(flag.id()).orElseThrow().text());
        assertEquals(general.text(), records.note(general.id()).orElseThrow().text());
        assertThrows(BankException.class, () -> records.append(flag));
        assertTrue(
                records.logs(source, new LogFilter(staff, Action.CREATE_NOTE, null, null)).size()
                        >= 2);
    }

    @Test
    void secondLegFailureRollsBackFirstLegBalanceAndLedger() throws Exception {
        try (var c =
                        DriverManager.getConnection(
                                baseUrl
                                        + (baseUrl.contains("?") ? "&" : "?")
                                        + "currentSchema="
                                        + schema,
                                user,
                                password);
                var s = c.prepareStatement("UPDATE accounts SET balance=? WHERE id=?")) {
            s.setBigDecimal(1, new BigDecimal("99999999999999999.99"));
            s.setLong(2, target);
            s.executeUpdate();
        }
        assertThrows(
                BankException.class,
                () -> service.transfer(customer, source, target, BigDecimal.ONE));
        assertEquals(new BigDecimal("100.00"), balance(source));
        assertEquals(new BigDecimal("99999999999999999.99"), balance(target));
        assertTrue(
                bank.history(
                                source,
                                new TransactionFilter(TransactionType.TRANSFER_OUT, null, null))
                        .isEmpty());
        assertTrue(bank.history(target, new TransactionFilter(null, null, null)).isEmpty());
    }

    @Test
    void daoRechecksStatusOwnershipFundsAndClosureUnderLock() {
        assertThrows(
                BankException.class,
                () ->
                        bank.move(
                                source,
                                null,
                                BigDecimal.ONE,
                                TransactionType.WITHDRAWAL,
                                bob,
                                null));
        assertThrows(
                BankException.class,
                () ->
                        bank.move(
                                source,
                                null,
                                new BigDecimal("101.00"),
                                TransactionType.WITHDRAWAL,
                                alice,
                                null));
        assertThrows(BankException.class, () -> bank.closeAccount(source, alice));
        service.changeStatus(employee, source, Status.FROZEN, "Review");
        assertThrows(
                BankException.class,
                () ->
                        bank.move(
                                source,
                                target,
                                BigDecimal.ONE,
                                TransactionType.TRANSFER_OUT,
                                alice,
                                null));
        assertThrows(BankException.class, () -> bank.closeAccount(source, alice));
        service.changeStatus(employee, source, Status.ACTIVE, "Verified");
        bank.closeAccount(target, bob);
        assertThrows(BankException.class, () -> bank.changeStatus(target, Status.ACTIVE));
        assertThrows(
                BankException.class,
                () ->
                        bank.move(
                                source,
                                target,
                                BigDecimal.ONE,
                                TransactionType.TRANSFER_OUT,
                                alice,
                                null));
    }

    @Test
    void concurrentWithdrawalsNeverOverdrawOrLoseUpdates() throws Exception {
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Future<Boolean>> jobs = new ArrayList<>();
            for (int i = 0; i < 10; i++)
                jobs.add(
                        pool.submit(
                                () -> {
                                    try {
                                        bank.move(
                                                source,
                                                null,
                                                new BigDecimal("20.00"),
                                                TransactionType.WITHDRAWAL,
                                                alice,
                                                null);
                                        return true;
                                    } catch (BankException e) {
                                        if (!e.getMessage().equals("Insufficient funds.")) throw e;
                                        return false;
                                    }
                                }));
            int success = 0;
            for (var job : jobs) if (job.get(15, TimeUnit.SECONDS)) success++;
            assertEquals(5, success);
            assertEquals(new BigDecimal("0.00"), balance(source));
            assertEquals(
                    5,
                    bank.history(
                                    source,
                                    new TransactionFilter(TransactionType.WITHDRAWAL, null, null))
                            .size());
        }
    }

    @Test
    void oppositeDirectionTransfersUseOrderedLocks() throws Exception {
        bank.move(target, null, new BigDecimal("100.00"), TransactionType.DEPOSIT, bob, null);
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Future<?>> jobs = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                boolean outgoing = i % 2 == 0;
                jobs.add(
                        pool.submit(
                                () ->
                                        bank.move(
                                                outgoing ? source : target,
                                                outgoing ? target : source,
                                                BigDecimal.ONE,
                                                TransactionType.TRANSFER_OUT,
                                                outgoing ? alice : bob,
                                                null)));
            }
            for (var job : jobs) job.get(15, TimeUnit.SECONDS);
        }
        assertEquals(new BigDecimal("100.00"), balance(source));
        assertEquals(new BigDecimal("100.00"), balance(target));
        assertEquals(21, bank.history(source, new TransactionFilter(null, null, null)).size());
    }

    @Test
    void failedMongoWritesLeaveRealSqlWireCommittedAndWarnEmployee() {
        NoteDao unavailable = mock(NoteDao.class);
        ActivityDao unavailableLogs = mock(ActivityDao.class);
        doThrow(new BankException("Mongo down")).when(unavailable).append(any());
        doThrow(new BankException("Mongo down")).when(unavailableLogs).append(any());
        BankService isolated = new BankService(bank, unavailable, unavailableLogs);
        Session staffSession = isolated.login(Role.EMPLOYEE, "staff", PASSWORD.toCharArray());
        var outcome =
                isolated.wire(staffSession, source, target, BigDecimal.TEN, "Customer request");
        assertEquals(3, outcome.warnings().size());
        assertEquals(new BigDecimal("90.00"), balance(source));
        assertEquals(new BigDecimal("10.00"), balance(target));
        assertEquals(
                1,
                bank.history(source, new TransactionFilter(TransactionType.WIRE_OUT, null, null))
                        .size());
    }

    @Test
    void draftCrudHasOwnerIsolationRevisionChecksAndPhysicalDelete() {
        var original =
                service.createDraft(
                                employee,
                                source,
                                "Working review",
                                null,
                                List.of("draft", "suspicious-activity"))
                        .value();
        assertEquals(1, service.drafts(employee, source).size());
        assertTrue(records.note(original.note().id()).isEmpty());
        assertTrue(records.openFlagAccounts().isEmpty());
        assertTrue(
                records.notes(source, new NoteFilter(List.of(), TagMatch.ANY, null, null, null))
                        .isEmpty());
        var secondStaff = bank.createEmployee("second", HASH, "Second employee");
        var second = service.login(Role.EMPLOYEE, "second", PASSWORD.toCharArray());
        assertTrue(service.drafts(second, null).isEmpty());
        assertThrows(
                BankException.class, () -> service.deleteDraft(second, original.note().id(), 1));
        var updated =
                service.updateDraft(
                                employee,
                                original.note().id(),
                                1,
                                "Revised working copy",
                                null,
                                List.of("general"))
                        .value();
        assertEquals(2, updated.revision());
        assertEquals(
                "Revised working copy",
                records.draft(original.note().id()).orElseThrow().note().text());
        assertThrows(
                ConflictException.class, () -> records.deleteDraft(original.note().id(), staff, 1));
        assertThrows(
                ConflictException.class,
                () -> records.deleteDraft(original.note().id(), secondStaff.id(), 2));
        service.deleteDraft(employee, original.note().id(), 2);
        assertTrue(records.draft(original.note().id()).isEmpty());
        assertEquals(
                0,
                mongo.getDatabase(schema)
                        .getCollection("account_notes")
                        .countDocuments(
                                new org.bson.Document("_id", original.note().id().toString())));
        assertEquals(
                1,
                records.logs(source, new LogFilter(staff, Action.DELETE_DRAFT, null, null)).size());
    }

    @Test
    void publishingDraftIsAtomicAndPermanentlyDisablesUpdateAndDelete() throws Exception {
        var draft =
                service.createDraft(
                                employee,
                                source,
                                "Review this activity",
                                null,
                                List.of("suspicious-activity"))
                        .value();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks =
                    List.of(
                            pool.submit(
                                    () -> {
                                        try {
                                            records.publishDraft(
                                                    draft.note().id(), staff, 1, Instant.now());
                                            return true;
                                        } catch (ConflictException e) {
                                            return false;
                                        }
                                    }),
                            pool.submit(
                                    () -> {
                                        try {
                                            records.publishDraft(
                                                    draft.note().id(), staff, 1, Instant.now());
                                            return true;
                                        } catch (ConflictException e) {
                                            return false;
                                        }
                                    }));
            int success = 0;
            for (var task : tasks) if (task.get(15, TimeUnit.SECONDS)) success++;
            assertEquals(1, success);
        }
        assertTrue(records.draft(draft.note().id()).isEmpty());
        assertTrue(records.note(draft.note().id()).isPresent());
        assertEquals(List.of(source), records.openFlagAccounts());
        assertThrows(
                ConflictException.class,
                () -> records.updateDraft(new NoteDraft(draft.note(), 2, Instant.now()), 1));
        assertThrows(
                ConflictException.class, () -> records.deleteDraft(draft.note().id(), staff, 1));
        assertEquals("Review this activity", records.note(draft.note().id()).orElseThrow().text());
    }

    @Test
    void legacyPublishedNotesRemainVisibleAndCannotBeTreatedAsDrafts() {
        UUID id = UUID.randomUUID();
        mongo.getDatabase(schema)
                .getCollection("account_notes")
                .insertOne(
                        new org.bson.Document("_id", id.toString())
                                .append("accountId", source)
                                .append("employeeId", staff)
                                .append("category", "GENERAL")
                                .append("text", "Legacy permanent note")
                                .append("createdAt", new java.util.Date())
                                .append("tags", List.of()));
        records.initializeIndexes();
        assertTrue(records.note(id).isPresent());
        assertEquals(
                1,
                records.notes(source, new NoteFilter(List.of(), TagMatch.ANY, null, null, null))
                        .size());
        assertTrue(records.draft(id).isEmpty());
        assertThrows(ConflictException.class, () -> records.deleteDraft(id, staff, 1));
        assertTrue(records.note(id).isPresent());
    }

    @Test
    void demoSecretsRotateWithoutResettingBalancesOrExposingPlaintext() {
        String firstSecret = TestSecrets.password(), secondSecret = TestSecrets.password();
        char[] supplied = firstSecret.toCharArray();
        try (var first = com.revature.bank.web.DemoData.seed(bank, service, supplied)) {
            assertEquals('\0', supplied[0]);
            var demoSession = first.login(Role.CUSTOMER);
            var before = service.myAccounts(demoSession);
            assertEquals(2, before.size());
            try (var rotated =
                    com.revature.bank.web.DemoData.seed(
                            bank, service, secondSecret.toCharArray())) {
                assertThrows(
                        BankException.class,
                        () -> service.login(Role.CUSTOMER, "demo.alex", firstSecret.toCharArray()));
                var current = rotated.login(Role.CUSTOMER);
                assertEquals(before, service.myAccounts(current));
                String encoded = bank.customerCredential("demo.alex").orElseThrow().hash();
                assertFalse(encoded.contains(secondSecret));
                assertTrue(Passwords.verify(secondSecret.toCharArray(), encoded));
                var employeeSession = rotated.login(Role.EMPLOYEE);
                assertEquals("Jordan Ellis", service.employeeProfile(employeeSession).name());
                service.logout(current);
                service.logout(employeeSession);
            }
            service.logout(demoSession);
        }
        var closed =
                com.revature.bank.web.DemoData.seed(
                        bank, service, TestSecrets.password().toCharArray());
        closed.close();
        assertThrows(BankException.class, () -> closed.login(Role.CUSTOMER));
    }

    @Test
    void tagSearchMatchesAnyAllAccountAuthorDatesAndExcludesPrivateDrafts() {
        var both =
                service.addNote(
                                employee,
                                source,
                                "Both topics",
                                null,
                                List.of(" Wire Transfer ", "Customer Request"))
                        .value();
        var one =
                service.addNote(employee, target, "One topic", null, List.of("wire-transfer"))
                        .value();
        service.createDraft(
                employee, source, "Private draft", null, List.of("private-only", "wire-transfer"));
        var any =
                new NoteFilter(
                        List.of("wire-transfer", "customer-request"),
                        TagMatch.ANY,
                        null,
                        null,
                        null);
        var all =
                new NoteFilter(
                        List.of("wire-transfer", "customer-request"),
                        TagMatch.ALL,
                        staff,
                        null,
                        null);
        assertEquals(
                Set.of(both.id(), one.id()),
                new HashSet<>(
                        service.notes(employee, null, any).value().stream()
                                .map(AccountNote::id)
                                .toList()));
        assertEquals(
                List.of(both.id()),
                service.notes(employee, source, all).value().stream()
                        .map(AccountNote::id)
                        .toList());
        assertTrue(service.notes(employee, target, all).value().isEmpty());
        assertTrue(
                service.notes(
                                employee,
                                null,
                                new NoteFilter(List.of("absent"), TagMatch.ANY, null, null, null))
                        .value()
                        .isEmpty());
        assertTrue(
                service.notes(
                                employee,
                                null,
                                new NoteFilter(
                                        List.of("wire-transfer"),
                                        TagMatch.ANY,
                                        staff + 1,
                                        null,
                                        null))
                        .value()
                        .isEmpty());
        assertTrue(
                service.notes(
                                employee,
                                null,
                                new NoteFilter(
                                        List.of("wire-transfer"),
                                        TagMatch.ANY,
                                        null,
                                        Instant.now().plusSeconds(60),
                                        null))
                        .value()
                        .isEmpty());
        assertEquals(List.of("customer-request", "wire-transfer"), records.distinctTags());
        assertFalse(service.suggestedTags(employee).contains("private-only"));
        var collection = mongo.getDatabase(schema).getCollection("account_notes");
        assertFalse(
                collection
                        .find(new org.bson.Document("_id", both.id().toString()))
                        .first()
                        .containsKey("category"));
        var explain =
                mongo.getDatabase(schema)
                        .runCommand(
                                new org.bson.Document(
                                        "explain",
                                        new org.bson.Document("find", "account_notes")
                                                .append(
                                                        "filter",
                                                        new org.bson.Document(
                                                                "tags", "wire-transfer"))
                                                .append("hint", "tags_1")));
        assertTrue(explain.toJson().contains("\"isMultiKey\": true"), explain.toJson());
    }

    @Test
    void legacyMigrationNormalizesTagsPreservesRecordsAndIsSafeToRepeat() {
        var collection = mongo.getDatabase(schema).getCollection("account_notes");
        String flagId = UUID.randomUUID().toString(), resolutionId = UUID.randomUUID().toString();
        var created = new java.util.Date(1700000000000L);
        collection.insertOne(
                new org.bson.Document("_id", flagId)
                        .append("accountId", source)
                        .append("employeeId", staff)
                        .append("category", "SUSPICIOUS_ACTIVITY")
                        .append("text", "Original text")
                        .append("createdAt", created)
                        .append("tags", List.of(" Customer Request ", "customer-request")));
        records.initializeIndexes();
        var migrated = collection.find(new org.bson.Document("_id", flagId)).first();
        assertFalse(migrated.containsKey("category"));
        assertEquals(
                List.of("customer-request", "suspicious-activity"),
                migrated.getList("tags", String.class));
        assertEquals("Original text", migrated.getString("text"));
        assertEquals(created, migrated.getDate("createdAt"));
        assertEquals(staff, migrated.getLong("employeeId"));
        assertEquals(List.of(source), records.openFlagAccounts());
        collection.insertOne(
                new org.bson.Document("_id", resolutionId)
                        .append("accountId", source)
                        .append("employeeId", staff)
                        .append("category", "FLAG_RESOLUTION")
                        .append("text", "Reviewed")
                        .append("createdAt", new java.util.Date(created.getTime() + 1000))
                        .append("tags", List.of())
                        .append("resolvesNoteId", flagId));
        records.initializeIndexes();
        assertTrue(records.openFlagAccounts().isEmpty());
        records.initializeIndexes();
        assertEquals(migrated, collection.find(new org.bson.Document("_id", flagId)).first());
        // A new unrelated flag remains open despite the earlier resolution.
        service.addNote(employee, source, "New concern", null, List.of("suspicious-activity"));
        assertEquals(List.of(source), records.openFlagAccounts());
    }
}
