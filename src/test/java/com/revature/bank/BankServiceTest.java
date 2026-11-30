package com.revature.bank;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.revature.bank.dao.*;
import com.revature.bank.model.Models.*;
import com.revature.bank.service.*;
import com.revature.bank.service.BankService.Session;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

// Business-rule tests with mock DAOs, so no database server is required.
class BankServiceTest {
    static final String PASSWORD = TestSecrets.password();
    static final String HASH = Passwords.hash(PASSWORD.toCharArray());
    BankingDao bank;
    NoteDao notes;
    ActivityDao logs;
    BankService service;
    Account source, target;
    Session customer, employee;
    Instant now = Instant.parse("2026-11-03T12:00:00Z");

    @BeforeEach
    void setup() {
        bank = mock(BankingDao.class);
        notes = mock(NoteDao.class);
        logs = mock(ActivityDao.class);
        service = new BankService(bank, notes, logs, Clock.fixed(now, ZoneOffset.UTC));
        when(bank.customerCredential("alice")).thenReturn(Optional.of(new Credential(10, HASH)));
        when(bank.employeeCredential("staff")).thenReturn(Optional.of(new Credential(30, HASH)));
        customer = service.login(Role.CUSTOMER, "alice", PASSWORD.toCharArray());
        employee = service.login(Role.EMPLOYEE, "staff", PASSWORD.toCharArray());
        source = new Account(1, 10, AccountType.CHECKING, Status.ACTIVE, new BigDecimal("100.00"));
        target = new Account(2, 20, AccountType.SAVINGS, Status.ACTIVE, new BigDecimal("25.00"));
        when(bank.account(1)).thenReturn(Optional.of(source));
        when(bank.account(2)).thenReturn(Optional.of(target));
        when(bank.customer(10))
                .thenReturn(Optional.of(new Customer(10, "alice", "Alice", "alice@example.test")));
        when(bank.move(
                        anyLong(),
                        nullable(Long.class),
                        any(),
                        any(),
                        nullable(Long.class),
                        nullable(Long.class)))
                .thenAnswer(
                        inv -> {
                            long account = inv.getArgument(0);
                            Long destination = inv.getArgument(1);
                            BigDecimal amount = inv.getArgument(2);
                            TransactionType type = inv.getArgument(3);
                            Long staff = inv.getArgument(5);
                            UUID operation = UUID.randomUUID();
                            var first =
                                    new Transaction(
                                            UUID.randomUUID(),
                                            operation,
                                            account,
                                            destination,
                                            type,
                                            amount,
                                            new BigDecimal("90.00"),
                                            now,
                                            staff);
                            if (destination == null) return List.of(first);
                            return List.of(
                                    first,
                                    new Transaction(
                                            UUID.randomUUID(),
                                            operation,
                                            destination,
                                            account,
                                            type == TransactionType.WIRE_OUT
                                                    ? TransactionType.WIRE_IN
                                                    : TransactionType.TRANSFER_IN,
                                            amount,
                                            new BigDecimal("35.00"),
                                            now,
                                            staff));
                        });
    }

    @Test
    void registrationNormalizesAndHashesAndClearsPassword() {
        String generated = TestSecrets.password();
        char[] secret = generated.toCharArray();
        service.register(" New.User ", secret, " Ada ", " ADA@EXAMPLE.TEST ");
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(bank)
                .createCustomer(eq("new.user"), hash.capture(), eq("Ada"), eq("ada@example.test"));
        assertTrue(Passwords.verify(generated.toCharArray(), hash.getValue()));
        assertFalse(hash.getValue().contains(generated));
        assertEquals('\0', secret[0]);
    }

    @Test
    void invalidRegistrationNeverReachesDao() {
        assertThrows(
                BankException.class,
                () -> service.register("bad name", "short".toCharArray(), "A", "bad"));
        verify(bank, never()).createCustomer(any(), any(), any(), any());
    }

    @Test
    void authenticationRejectsWrongPasswordAndUnknownUser() {
        when(bank.customerCredential("missing")).thenReturn(Optional.empty());
        char[] wrong = "wrong-password-123".toCharArray();
        assertThrows(BankException.class, () -> service.login(Role.CUSTOMER, "alice", wrong));
        assertEquals('\0', wrong[0]);
        assertThrows(
                BankException.class,
                () -> service.login(Role.CUSTOMER, "missing", PASSWORD.toCharArray()));
    }

    @Test
    void logoutAndForeignSessionInvalidateAccess() {
        service.logout(customer);
        assertThrows(BankException.class, () -> service.myAccounts(customer));
        BankService other = new BankService(bank, notes, logs);
        assertThrows(BankException.class, () -> other.myAccounts(employee));
        assertThrows(BankException.class, () -> service.myAccounts(null));
    }

    @Test
    void customerCannotAccessAnyEmployeeOperation() {
        assertAll(
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.searchCustomers(customer, "alice")),
                () ->
                        assertThrows(
                                BankException.class, () -> service.customerAccounts(customer, 10)),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.wire(customer, 1, 2, BigDecimal.ONE, "reason")),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.changeStatus(customer, 1, Status.FROZEN, "reason")),
                () ->
                        assertThrows(
                                BankException.class,
                                () ->
                                        service.addNote(
                                                customer, 1, "note", null, List.of("general"))),
                () ->
                        assertThrows(
                                BankException.class,
                                () ->
                                        service.notes(
                                                customer,
                                                1L,
                                                new NoteFilter(
                                                        List.of(),
                                                        TagMatch.ANY,
                                                        null,
                                                        null,
                                                        null))),
                () ->
                        assertThrows(
                                BankException.class,
                                () ->
                                        service.logs(
                                                customer,
                                                1,
                                                new LogFilter(null, null, null, null))),
                () -> assertThrows(BankException.class, () -> service.openFlags(customer)),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.resolveFlag(customer, UUID.randomUUID(), "reason")));
        verifyNoInteractions(notes, logs);
    }

    @Test
    void employeeCannotPerformCustomerOnlyOperations() {
        assertAll(
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.updateProfile(employee, "Staff", "a@example.test")),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.openAccount(employee, AccountType.CHECKING)),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.deposit(employee, 1, BigDecimal.ONE)),
                () -> assertThrows(BankException.class, () -> service.closeAccount(employee, 1)));
    }

    @Test
    void profileUpdateAndAccountCreationUseAuthenticatedCustomerId() {
        service.updateProfile(customer, " New Name ", "NEW@EXAMPLE.TEST");
        verify(bank).updateCustomer(10, "New Name", "new@example.test");
        service.openAccount(customer, AccountType.CHECKING);
        service.openAccount(customer, AccountType.SAVINGS);
        verify(bank).openAccount(10, AccountType.CHECKING);
        verify(bank).openAccount(10, AccountType.SAVINGS);
    }

    @Test
    void ownershipProtectsBalancesHistoryClosureAndMoney() {
        assertAll(
                () -> assertThrows(BankException.class, () -> service.account(customer, 2)),
                () ->
                        assertThrows(
                                BankException.class,
                                () ->
                                        service.history(
                                                customer,
                                                2,
                                                new TransactionFilter(null, null, null))),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.deposit(customer, 2, BigDecimal.ONE)),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.withdraw(customer, 2, BigDecimal.ONE)),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.transfer(customer, 2, 1, BigDecimal.ONE)),
                () -> assertThrows(BankException.class, () -> service.closeAccount(customer, 2)));
    }

    @Test
    void depositWithdrawalAndCrossCustomerTransferAreDelegatedAtomically() {
        service.deposit(customer, 1, new BigDecimal("10"));
        service.withdraw(customer, 1, new BigDecimal("10.00"));
        List<Transaction> result = service.transfer(customer, 1, 2, new BigDecimal("10.00"));
        verify(bank).move(1, null, new BigDecimal("10.00"), TransactionType.DEPOSIT, 10L, null);
        verify(bank).move(1, null, new BigDecimal("10.00"), TransactionType.WITHDRAWAL, 10L, null);
        verify(bank).move(1, 2L, new BigDecimal("10.00"), TransactionType.TRANSFER_OUT, 10L, null);
        assertEquals(result.get(0).operationId(), result.get(1).operationId());
        verifyNoInteractions(notes, logs);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "0.001", "100000000000000000"})
    void invalidMoneyIsRejected(String amount) {
        assertThrows(
                BankException.class, () -> service.deposit(customer, 1, new BigDecimal(amount)));
        verify(bank, never()).move(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void insufficientFundsSelfTransferAndMissingDestinationAreRejected() {
        when(bank.account(3)).thenReturn(Optional.empty());
        assertThrows(
                BankException.class, () -> service.withdraw(customer, 1, new BigDecimal("100.01")));
        assertThrows(BankException.class, () -> service.transfer(customer, 1, 1, BigDecimal.ONE));
        assertThrows(BankException.class, () -> service.transfer(customer, 1, 3, BigDecimal.ONE));
        verify(bank, never()).move(anyLong(), any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(
            value = Status.class,
            names = {"FROZEN", "CLOSED"})
    void inactiveSourceRejectsMoney(Status status) {
        when(bank.account(1))
                .thenReturn(
                        Optional.of(
                                new Account(
                                        1, 10, AccountType.CHECKING, status, source.balance())));
        assertThrows(BankException.class, () -> service.deposit(customer, 1, BigDecimal.ONE));
        assertThrows(BankException.class, () -> service.withdraw(customer, 1, BigDecimal.ONE));
        assertThrows(BankException.class, () -> service.transfer(customer, 1, 2, BigDecimal.ONE));
        assertThrows(
                BankException.class, () -> service.wire(employee, 1, 2, BigDecimal.ONE, "request"));
    }

    @Test
    void inactiveDestinationRejectsTransfers() {
        when(bank.account(2))
                .thenReturn(
                        Optional.of(
                                new Account(
                                        2,
                                        20,
                                        AccountType.SAVINGS,
                                        Status.FROZEN,
                                        target.balance())));
        assertThrows(BankException.class, () -> service.transfer(customer, 1, 2, BigDecimal.ONE));
        verify(bank, never()).move(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void onlyActiveEmptyAccountsCanClose() {
        assertThrows(BankException.class, () -> service.closeAccount(customer, 1));
        when(bank.account(1))
                .thenReturn(
                        Optional.of(
                                new Account(
                                        1,
                                        10,
                                        AccountType.CHECKING,
                                        Status.ACTIVE,
                                        new BigDecimal("0.00"))));
        service.closeAccount(customer, 1);
        verify(bank).closeAccount(1, 10);
    }

    @Test
    void wireRequiresNonblankReasonBeforeMovingMoney() {
        assertThrows(BankException.class, () -> service.wire(employee, 1, 2, BigDecimal.TEN, " "));
        verify(bank, never()).move(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void wireCreatesLinkedNoteAndLogsBothAccounts() {
        var result = service.wire(employee, 1, 2, BigDecimal.TEN, "At Alice's request");
        assertTrue(result.warnings().isEmpty());
        var captured = org.mockito.ArgumentCaptor.forClass(AccountNote.class);
        verify(notes).append(captured.capture());
        assertTrue(captured.getValue().tags().contains("wire-transfer"));
        assertEquals(30, captured.getValue().employeeId());
        assertEquals(result.value().getFirst().id(), captured.getValue().transactionId());
        verify(logs).append(argThat(l -> l.action() == Action.WIRE_TRANSFER && l.accountId() == 1));
        verify(logs).append(argThat(l -> l.action() == Action.WIRE_TRANSFER && l.accountId() == 2));
    }

    @Test
    void mongoNoteAndLogFailuresDoNotHideCommittedWire() {
        doThrow(new BankException("unavailable")).when(notes).append(any());
        doThrow(new BankException("unavailable")).when(logs).append(any());
        var result = service.wire(employee, 1, 2, BigDecimal.TEN, "Requested wire");
        assertEquals(2, result.value().size());
        assertEquals(3, result.warnings().size());
        assertTrue(result.warnings().getFirst().contains("Do not repeat"));
        verify(bank, times(1))
                .move(1, 2L, new BigDecimal("10.00"), TransactionType.WIRE_OUT, null, 30L);
    }

    @Test
    void destinationMetadataReadFailureDoesNotDisguiseSuccessfulWire() {
        when(bank.account(2))
                .thenReturn(Optional.of(target))
                .thenThrow(new BankException("SQL unavailable"));
        var result = service.wire(employee, 1, 2, BigDecimal.TEN, "Requested wire");
        assertEquals(2, result.value().size());
        assertEquals(1, result.warnings().size());
    }

    @Test
    void sqlFailureDoesNotCreateRelatedNoteOrAudit() {
        when(bank.move(anyLong(), any(), any(), any(), any(), any()))
                .thenThrow(new BankException("SQL failed"));
        assertThrows(
                BankException.class,
                () -> service.wire(employee, 1, 2, BigDecimal.TEN, "Requested wire"));
        verifyNoInteractions(notes, logs);
    }

    @Test
    void freezingAndUnfreezingRequireReasonAndCreateAudit() {
        when(bank.changeStatus(1, Status.FROZEN))
                .thenReturn(
                        new Account(1, 10, AccountType.CHECKING, Status.FROZEN, source.balance()));
        assertThrows(
                BankException.class, () -> service.changeStatus(employee, 1, Status.FROZEN, " "));
        service.changeStatus(employee, 1, Status.FROZEN, "Review compromise");
        verify(logs).append(argThat(l -> l.action() == Action.FREEZE));
        when(bank.account(1))
                .thenReturn(
                        Optional.of(
                                new Account(
                                        1,
                                        10,
                                        AccountType.CHECKING,
                                        Status.FROZEN,
                                        source.balance())));
        when(bank.changeStatus(1, Status.ACTIVE)).thenReturn(source);
        service.changeStatus(employee, 1, Status.ACTIVE, "Identity verified");
        verify(logs).append(argThat(l -> l.action() == Action.UNFREEZE));
        assertThrows(
                BankException.class,
                () -> service.changeStatus(employee, 1, Status.CLOSED, "invalid"));
    }

    @Test
    void statusChangeSurvivesNoteOutageWithWarning() {
        when(bank.changeStatus(1, Status.FROZEN))
                .thenReturn(
                        new Account(1, 10, AccountType.CHECKING, Status.FROZEN, source.balance()));
        doThrow(new BankException("down")).when(notes).append(any());
        assertEquals(
                Status.FROZEN,
                service.changeStatus(employee, 1, Status.FROZEN, "Reason").value().status());
    }

    @Test
    void notesValidateLinkedTransactionAndPreserveIdentityAndTags() {
        UUID tx = UUID.randomUUID();
        when(bank.transaction(tx))
                .thenReturn(
                        Optional.of(
                                new Transaction(
                                        tx,
                                        UUID.randomUUID(),
                                        1,
                                        null,
                                        TransactionType.DEPOSIT,
                                        BigDecimal.TEN,
                                        BigDecimal.TEN,
                                        now,
                                        null)));
        var note =
                service.addNote(
                                employee,
                                1,
                                "Review transfer",
                                tx,
                                List.of(" review ", "review", "suspicious-activity"))
                        .value();
        assertEquals(List.of("review", "suspicious-activity"), note.tags());
        assertEquals(now, note.createdAt());
        assertEquals(30, note.employeeId());
        when(bank.transaction(tx))
                .thenReturn(
                        Optional.of(
                                new Transaction(
                                        tx,
                                        UUID.randomUUID(),
                                        2,
                                        null,
                                        TransactionType.DEPOSIT,
                                        BigDecimal.TEN,
                                        BigDecimal.TEN,
                                        now,
                                        null)));
        assertThrows(
                BankException.class,
                () -> service.addNote(employee, 1, "bad link", tx, List.of("general")));
        assertThrows(
                BankException.class,
                () -> service.addNote(employee, 1, "missing tags", null, List.of()));
    }

    @Test
    void noteWriteFailureIsReportedAndNoCreateAuditIsWritten() {
        doThrow(new BankException("down")).when(notes).append(any());
        assertThrows(
                BankException.class,
                () -> service.addNote(employee, 1, "Note", null, List.of("general")));
        verifyNoInteractions(logs);
    }

    @Test
    void flagResolutionIsAppendOnlyAndLinkedToOriginal() {
        UUID original = UUID.randomUUID();
        AccountNote flag =
                new AccountNote(
                        original, 1, 30, "Review", now, null, List.of("suspicious-activity"), null);
        when(notes.note(original)).thenReturn(Optional.of(flag));
        var result = service.resolveFlag(employee, original, "Investigated and cleared").value();
        assertNotEquals(original, result.id());
        assertEquals(original, result.resolvesNoteId());
        assertEquals(List.of("resolved"), result.tags());
        verify(notes).append(result);
        verify(logs).append(argThat(l -> l.action() == Action.RESOLVE_FLAG));
    }

    @Test
    void historyNoteAndLogFiltersPassThroughWithDateValidation() {
        var transactions = new TransactionFilter(TransactionType.DEPOSIT, now.minusSeconds(1), now);
        service.history(customer, 1, transactions);
        verify(bank).history(1, transactions);
        var filter =
                new NoteFilter(List.of("general"), TagMatch.ANY, 30L, now.minusSeconds(1), now);
        service.notes(employee, 1L, filter);
        verify(notes).notes(1L, filter);
        var logFilter = new LogFilter(30L, Action.FREEZE, now.minusSeconds(1), now);
        service.logs(employee, 1, logFilter);
        verify(logs).logs(1, logFilter);
        assertThrows(
                BankException.class,
                () ->
                        service.history(
                                customer,
                                1,
                                new TransactionFilter(null, now, now.minusSeconds(1))));
        assertThrows(
                BankException.class,
                () ->
                        service.notes(
                                employee,
                                1L,
                                new NoteFilter(
                                        List.of(), TagMatch.ANY, null, now, now.minusSeconds(1))));
        assertThrows(
                BankException.class,
                () ->
                        service.logs(
                                employee, 1, new LogFilter(null, null, now, now.minusSeconds(1))));
    }

    @Test
    void employeeReadsAutomaticallyAuditViewsAndSurfaceLoggingFailure() {
        service.customerAccounts(employee, 10);
        service.account(employee, 1);
        service.history(employee, 1, new TransactionFilter(null, null, null));
        verify(logs).append(argThat(l -> l.action() == Action.VIEW_CUSTOMER));
        verify(logs).append(argThat(l -> l.action() == Action.VIEW_ACCOUNT));
        verify(logs).append(argThat(l -> l.action() == Action.VIEW_HISTORY));
        doThrow(new BankException("down")).when(logs).append(any());
        assertEquals(1, service.account(employee, 1).warnings().size());
    }

    @Test
    void managedDemoNamespaceCannotBeClaimedThroughRegistration() {
        char[] secret = TestSecrets.password().toCharArray();
        assertThrows(
                BankException.class,
                () -> service.register("DEMO.alex", secret, "Someone", "someone@example.test"));
        assertEquals('\0', secret[0]);
        verify(bank, never()).createCustomer(any(), any(), any(), any());
    }
}
