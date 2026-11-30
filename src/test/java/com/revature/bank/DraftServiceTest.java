package com.revature.bank;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.revature.bank.dao.*;
import com.revature.bank.model.Models.*;
import com.revature.bank.service.*;
import com.revature.bank.service.BankService.Session;

import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

// Checks draft privacy, author permissions, revisions, and permanent publication with mock DAOs.
class DraftServiceTest {
    static final String PASSWORD = TestSecrets.password(),
            HASH = Passwords.hash(PASSWORD.toCharArray());
    BankingDao bank;
    NoteDao notes;
    ActivityDao logs;
    BankService service;
    Session employee, customer;
    final Instant now = Instant.parse("2026-11-03T12:00:00Z");

    @BeforeEach
    void setup() {
        bank = mock(BankingDao.class);
        notes = mock(NoteDao.class);
        logs = mock(ActivityDao.class);
        when(bank.employeeCredential("staff")).thenReturn(Optional.of(new Credential(30, HASH)));
        when(bank.customerCredential("alice")).thenReturn(Optional.of(new Credential(10, HASH)));
        when(bank.account(1))
                .thenReturn(
                        Optional.of(
                                new Account(
                                        1,
                                        10,
                                        AccountType.CHECKING,
                                        Status.ACTIVE,
                                        BigDecimal.ZERO)));
        service = new BankService(bank, notes, logs, Clock.fixed(now, ZoneOffset.UTC));
        employee = service.login(Role.EMPLOYEE, "staff", PASSWORD.toCharArray());
        customer = service.login(Role.CUSTOMER, "alice", PASSWORD.toCharArray());
    }

    NoteDraft draft(long owner, long revision) {
        return new NoteDraft(
                new AccountNote(
                        UUID.randomUUID(),
                        1,
                        owner,
                        "Working copy",
                        now.minusSeconds(60),
                        null,
                        List.of("review"),
                        null),
                revision,
                now.minusSeconds(30));
    }

    @Test
    void creatingDraftKeepsItUnpublishedAndUsesSessionEmployee() {
        var result =
                service.createDraft(
                        employee,
                        1,
                        " Investigate ",
                        null,
                        List.of(" review ", "suspicious-activity"));
        assertEquals(30, result.value().note().employeeId());
        assertEquals(1, result.value().revision());
        assertEquals("Investigate", result.value().note().text());
        assertEquals(List.of("review", "suspicious-activity"), result.value().note().tags());
        verify(notes).createDraft(result.value());
        verify(notes, never()).append(any(AccountNote.class));
        verify(logs).append(argThat(l -> l.action() == Action.CREATE_DRAFT));
    }

    @Test
    void updatingDraftRetainsIdentityAndIncrementsRevision() {
        var original = draft(30, 2);
        when(notes.draft(original.note().id())).thenReturn(Optional.of(original));
        var updated =
                service.updateDraft(
                                employee,
                                original.note().id(),
                                2,
                                "Contacted customer",
                                null,
                                List.of("customer-contact"))
                        .value();
        assertEquals(3, updated.revision());
        assertEquals(original.note().id(), updated.note().id());
        assertEquals(original.note().createdAt(), updated.note().createdAt());
        assertEquals(now, updated.updatedAt());
        verify(notes).updateDraft(updated, 2);
        verify(logs).append(argThat(l -> l.action() == Action.UPDATE_DRAFT));
    }

    @Test
    void staleRevisionAndAnotherEmployeesDraftAreRejected() {
        var original = draft(30, 2);
        when(notes.draft(original.note().id())).thenReturn(Optional.of(original));
        assertThrows(
                ConflictException.class,
                () -> service.deleteDraft(employee, original.note().id(), 1));
        var foreign = draft(31, 1);
        when(notes.draft(foreign.note().id())).thenReturn(Optional.of(foreign));
        assertAll(
                () ->
                        assertThrows(
                                BankException.class,
                                () ->
                                        service.updateDraft(
                                                employee,
                                                foreign.note().id(),
                                                1,
                                                "Edit",
                                                null,
                                                List.of("general"))),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.deleteDraft(employee, foreign.note().id(), 1)),
                () ->
                        assertThrows(
                                BankException.class,
                                () -> service.publishDraft(employee, foreign.note().id(), 1)));
        verify(notes, never()).deleteDraft(any(), anyLong(), anyLong());
        verify(notes, never()).publishDraft(any(), anyLong(), anyLong(), any());
    }

    @Test
    void customersCannotUseAnyDraftOperation() {
        UUID id = UUID.randomUUID();
        assertAll(
                () -> assertThrows(BankException.class, () -> service.drafts(customer, null)),
                () ->
                        assertThrows(
                                BankException.class,
                                () ->
                                        service.createDraft(
                                                customer, 1, "Text", null, List.of("general"))),
                () ->
                        assertThrows(
                                BankException.class,
                                () ->
                                        service.updateDraft(
                                                customer, id, 1, "Text", null, List.of("general"))),
                () -> assertThrows(BankException.class, () -> service.deleteDraft(customer, id, 1)),
                () ->
                        assertThrows(
                                BankException.class, () -> service.publishDraft(customer, id, 1)));
        verifyNoInteractions(notes, logs);
    }

    @Test
    void listIsAlwaysScopedToAuthenticatedEmployee() {
        service.drafts(employee, null);
        service.drafts(employee, 1L);
        verify(notes).drafts(30, null);
        verify(notes).drafts(30, 1L);
    }

    @Test
    void deleteIsGuardedByOwnerAndRevisionAndLeavesAuditRecord() {
        var original = draft(30, 2);
        when(notes.draft(original.note().id())).thenReturn(Optional.of(original));
        assertEquals(
                original.note().id(),
                service.deleteDraft(employee, original.note().id(), 2).value());
        verify(notes).deleteDraft(original.note().id(), 30, 2);
        verify(logs).append(argThat(l -> l.action() == Action.DELETE_DRAFT));
    }

    @Test
    void publishUsesAtomicDaoTransitionAndCreatesNoteAudit() {
        var original = draft(30, 1);
        when(notes.draft(original.note().id())).thenReturn(Optional.of(original));
        when(notes.publishDraft(original.note().id(), 30, 1, now)).thenReturn(original.note());
        assertEquals(
                original.note().id(),
                service.publishDraft(employee, original.note().id(), 1).value().id());
        verify(logs).append(argThat(l -> l.action() == Action.CREATE_NOTE));
        verify(notes, never()).append(any(AccountNote.class));
    }

    @Test
    void concurrentPublishConflictDoesNotLogSuccessfulCreation() {
        var original = draft(30, 1);
        when(notes.draft(original.note().id())).thenReturn(Optional.of(original));
        when(notes.publishDraft(any(), anyLong(), anyLong(), any()))
                .thenThrow(new ConflictException("Already published"));
        assertThrows(
                ConflictException.class,
                () -> service.publishDraft(employee, original.note().id(), 1));
        verifyNoInteractions(logs);
    }

    @Test
    void auditFailureDoesNotUndoCompletedDraftDeletion() {
        var original = draft(30, 1);
        when(notes.draft(original.note().id())).thenReturn(Optional.of(original));
        doThrow(new BankException("Audit unavailable")).when(logs).append(any());
        assertEquals(1, service.deleteDraft(employee, original.note().id(), 1).warnings().size());
        verify(notes).deleteDraft(original.note().id(), 30, 1);
    }

    @Test
    void invalidDraftPayloadNeverReachesPersistence() {
        assertThrows(
                BankException.class, () -> service.createDraft(employee, 1, "No", null, List.of()));
        assertThrows(
                BankException.class,
                () -> service.createDraft(employee, 1, " ", null, List.of("general")));
        assertThrows(
                BankException.class,
                () ->
                        service.createDraft(
                                employee, 1, "Text", null, Collections.nCopies(11, "tag")));
        verify(notes, never()).createDraft(any());
    }

    @Test
    void freeFormNotesKeepParagraphsAndRejectTerminalControlCodes() {
        var result =
                service.createDraft(
                                employee,
                                1,
                                "First line\r\nSecond line\twith detail",
                                null,
                                List.of("general"))
                        .value();
        assertEquals("First line\nSecond line\twith detail", result.note().text());
        assertThrows(
                BankException.class,
                () ->
                        service.createDraft(
                                employee,
                                1,
                                "Unsafe " + (char) 27 + "[31m",
                                null,
                                List.of("general")));
    }
}
