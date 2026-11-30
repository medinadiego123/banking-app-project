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
import java.time.Instant;
import java.util.*;

/** No live databases: verify the new tag rules at the service boundary. */
// Checks normalized tags, permissions, suggestions, and searches without live databases.
class TagServiceTest {
    static final String PASSWORD = TestSecrets.password(),
            HASH = Passwords.hash(PASSWORD.toCharArray());
    BankingDao bank;
    NoteDao notes;
    ActivityDao logs;
    BankService service;
    Session employee, customer;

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
                                        BigDecimal.TEN)));
        service = new BankService(bank, notes, logs);
        employee = service.login(Role.EMPLOYEE, "staff", PASSWORD.toCharArray());
        customer = service.login(Role.CUSTOMER, "alice", PASSWORD.toCharArray());
    }

    @Test
    void publishedNotesAndDraftsNormalizeBeforePersistence() {
        var input = List.of(" Customer Request ", "customer-request", "WIRE Transfer", "new topic");
        var expected = List.of("customer-request", "wire-transfer", "new-topic");
        var published = service.addNote(employee, 1, "Contacted customer", null, input).value();
        var draft = service.createDraft(employee, 1, "Working note", null, input).value();
        assertEquals(expected, published.tags());
        assertEquals(expected, draft.note().tags());
        verify(notes).append(published);
        verify(notes).createDraft(draft);
    }

    @Test
    void emptyBlankNullMalformedAndOversizedTagsAreRejected() {
        assertThrows(BankException.class, () -> service.addNote(employee, 1, "Note", null, null));
        for (List<String> tags :
                List.of(
                        List.<String>of(),
                        List.of(" "),
                        List.of("good", ""),
                        List.of("bad/tag"),
                        List.of("<script>"),
                        List.of("a".repeat(41)),
                        Collections.nCopies(11, "tag"))) {
            assertThrows(
                    BankException.class, () -> service.addNote(employee, 1, "Note", null, tags));
        }
        assertThrows(
                BankException.class,
                () ->
                        service.createDraft(
                                employee, 1, "Note", null, Arrays.asList("general", null)));
        verify(notes, never()).append(any());
        verify(notes, never()).createDraft(any());
    }

    @Test
    void tagRulesAreIndependentOfDefaultLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals(
                    List.of("identity-verified"),
                    Validation.tags(List.of("IDENTITY VERIFIED"), true));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void searchesNormalizeTagsAndPreserveMatchAuthorAndDates() {
        Instant from = Instant.parse("2026-11-01T00:00:00Z"), to = from.plusSeconds(60);
        var filter =
                new NoteFilter(
                        List.of(" Fraud Review ", "fraud-review"), TagMatch.ALL, 30L, from, to);
        service.notes(employee, null, filter);
        verify(notes)
                .notes(null, new NoteFilter(List.of("fraud-review"), TagMatch.ALL, 30L, from, to));
        verify(logs).append(argThat(l -> l.action() == Action.VIEW_NOTES && l.accountId() == null));
    }

    @Test
    void accountSearchChecksExistenceAndInvalidSearchNeverQueriesMongo() {
        assertThrows(
                BankException.class,
                () ->
                        service.notes(
                                employee,
                                99L,
                                new NoteFilter(List.of(), TagMatch.ANY, null, null, null)));
        assertThrows(
                BankException.class,
                () ->
                        service.notes(
                                employee,
                                null,
                                new NoteFilter(List.of(" "), TagMatch.ANY, null, null, null)));
        verify(notes, never()).notes(any(), any());
    }

    @Test
    void customersCannotSearchAcrossAccountsOrReadSuggestions() {
        assertThrows(
                BankException.class,
                () ->
                        service.notes(
                                customer,
                                null,
                                new NoteFilter(
                                        List.of("general"), TagMatch.ANY, null, null, null)));
        assertThrows(BankException.class, () -> service.suggestedTags(customer));
        verifyNoInteractions(notes);
    }

    @Test
    void suggestionsCombineStarterAndExistingPublishedTags() {
        when(notes.distinctTags()).thenReturn(List.of("new-topic", "general"));
        var suggestions = service.suggestedTags(employee);
        assertTrue(suggestions.containsAll(List.of("general", "wire-transfer", "new-topic")));
        assertEquals(1, suggestions.stream().filter("general"::equals).count());
    }

    @Test
    void arbitraryResolvedTagDoesNotBypassTargetedResolution() {
        UUID id = UUID.randomUUID();
        var ordinary =
                new AccountNote(
                        id, 1, 30, "General", Instant.now(), null, List.of("general"), null);
        when(notes.note(id)).thenReturn(Optional.of(ordinary));
        assertThrows(BankException.class, () -> service.resolveFlag(employee, id, "Resolved"));
        verify(notes, never()).append(any());
    }

    @Test
    void freezeAndUnfreezeAutomaticallyCreateTaggedNotes() {
        when(bank.changeStatus(1, Status.FROZEN))
                .thenReturn(
                        new Account(1, 10, AccountType.CHECKING, Status.FROZEN, BigDecimal.TEN));
        service.changeStatus(employee, 1, Status.FROZEN, "Review needed");
        verify(notes).append(argThat(n -> n.tags().equals(List.of("account-frozen"))));
        when(bank.account(1))
                .thenReturn(
                        Optional.of(
                                new Account(
                                        1,
                                        10,
                                        AccountType.CHECKING,
                                        Status.FROZEN,
                                        BigDecimal.TEN)));
        when(bank.changeStatus(1, Status.ACTIVE))
                .thenReturn(
                        new Account(1, 10, AccountType.CHECKING, Status.ACTIVE, BigDecimal.TEN));
        service.changeStatus(employee, 1, Status.ACTIVE, "Review complete");
        verify(notes).append(argThat(n -> n.tags().equals(List.of("account-unfrozen"))));
    }
}
