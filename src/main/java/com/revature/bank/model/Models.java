package com.revature.bank.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Immutable values shared across layers. Monetary amounts use decimal arithmetic. */
public final class Models {
    private Models() {}

    // Enums restrict values to known choices instead of unrelated free-text strings.
    public enum Role {
        CUSTOMER,
        EMPLOYEE
    }

    public enum AccountType {
        CHECKING,
        SAVINGS
    }

    public enum Status {
        ACTIVE,
        FROZEN,
        CLOSED
    }

    public enum TransactionType {
        DEPOSIT,
        WITHDRAWAL,
        TRANSFER_IN,
        TRANSFER_OUT,
        WIRE_IN,
        WIRE_OUT
    }

    public enum TagMatch {
        ANY,
        ALL
    }

    public enum Action {
        VIEW_CUSTOMER,
        VIEW_ACCOUNT,
        VIEW_HISTORY,
        WIRE_TRANSFER,
        FREEZE,
        UNFREEZE,
        CREATE_NOTE,
        VIEW_NOTES,
        VIEW_LOGS,
        VIEW_FLAGS,
        RESOLVE_FLAG,
        SEARCH_CUSTOMERS,
        CREATE_DRAFT,
        UPDATE_DRAFT,
        DELETE_DRAFT
    }

    // Records group related data and provide accessors, equality, and a readable representation.
    public record Customer(long id, String username, String name, String email) {}

    public record Employee(long id, String username, String name) {}

    /** Authentication records stay inside the authentication workflow and are never displayed. */
    public record Credential(long id, String hash) {
        @Override
        public String toString() {
            return "Credential[redacted]";
        }
    }

    public record Account(
            long id, long customerId, AccountType type, Status status, BigDecimal balance) {}

    public record Transaction(
            UUID id,
            UUID operationId,
            long accountId,
            Long counterpartyAccountId,
            TransactionType type,
            BigDecimal amount,
            BigDecimal resultingBalance,
            Instant createdAt,
            Long initiatedByEmployeeId) {}

    // Tags are the note's topics. resolvesNoteId links a resolution to one original flag.
    public record AccountNote(
            UUID id,
            long accountId,
            long employeeId,
            String text,
            Instant createdAt,
            UUID transactionId,
            List<String> tags,
            UUID resolvesNoteId) {
        public AccountNote {
            tags = List.copyOf(tags);
        }
    }

    /** Employee-private, unpublished working copy; published notes have no mutable draft API. */
    public record NoteDraft(AccountNote note, long revision, Instant updatedAt) {}

    public record ActivityLog(
            UUID id,
            long employeeId,
            Action action,
            Long accountId,
            Long customerId,
            Instant createdAt,
            String details) {}

    /** Inclusive time bounds. Null fields mean no filter. */
    // ANY means at least one requested tag; ALL means every requested tag.
    public record NoteFilter(
            List<String> tags, TagMatch match, Long author, Instant from, Instant to) {
        public NoteFilter {
            tags = tags == null ? List.of() : List.copyOf(tags);
            match = match == null ? TagMatch.ANY : match;
        }
    }

    public record LogFilter(Long employee, Action action, Instant from, Instant to) {}

    public record TransactionFilter(TransactionType type, Instant from, Instant to) {}

    /** A successful SQL operation may carry warnings about secondary MongoDB writes. */
    public record Outcome<T>(T value, List<String> warnings) {
        public Outcome {
            warnings = List.copyOf(warnings);
        }
    }
    public enum TicketStatus { OPEN, CLOSED }

    public record HelpTicket(long id, long customerId, String subject, TicketStatus status,
                             Instant createdAt) {}

    public record TicketReply(long employeeId, String message, Instant createdAt) {}

    public record TicketThread(HelpTicket ticket, String message, List<TicketReply> replies) {}
}
