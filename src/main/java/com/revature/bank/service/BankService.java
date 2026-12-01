package com.revature.bank.service;

import static com.revature.bank.service.Validation.*;

import com.revature.bank.dao.*;
import com.revature.bank.model.Models.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Banking rules shared by console and web. Calls storage interfaces rather than database drivers. */
public final class BankService {
    private final BankingDao bank;
    private final NoteDao notes;
    private final ActivityDao logs;
    private final Clock clock;
    private final ResetMailer resetMailer;
    private final Object credentialChanges = new Object();
    private static final SecureRandom RESET_RANDOM = new SecureRandom();
    private static final Duration RESET_LIFETIME = Duration.ofMinutes(30);
    private final Set<Session> sessions = ConcurrentHashMap.newKeySet();
    // Timing fallback for an unknown username. This hash never grants access to an account.
    private final String dummyHash = Passwords.hash("dummy-authentication-only".toCharArray());

    public BankService(BankingDao bank, NoteDao notes, ActivityDao logs) {
        this(bank, notes, logs, Clock.systemUTC());
    }

    public BankService(BankingDao bank, NoteDao notes, ActivityDao logs, Clock clock) {
        this(bank, notes, logs, clock, null);
    }

    public BankService(BankingDao bank, NoteDao notes, ActivityDao logs, Clock clock,
                       ResetMailer resetMailer) {
        this.resetMailer = resetMailer;
        this.bank = Objects.requireNonNull(bank);
        this.notes = Objects.requireNonNull(notes);
        this.logs = Objects.requireNonNull(logs);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Only this service creates sessions. A caller cannot invent a signed-in user ID or role. */
    public static final class Session {
        private final long userId;
        private final Role role;

        private Session(long userId, Role role) {
            this.userId = userId;
            this.role = role;
        }

        public long userId() {
            return userId;
        }

        public Role role() {
            return role;
        }
    }

    // 1. SIGN-IN AND SESSIONS
    // Validate profile fields and save a password hash, then clear the input password array.
    public Customer register(String username, char[] password, String name, String email) {
        try {
            String normalized = username(username);
            if (normalized.startsWith("demo."))
                throw new BankException(
                        "Usernames starting with demo. are reserved for managed public-demo"
                                + " identities.");
            return bank.createCustomer(
                    normalized, Passwords.hash(password), text(name, "Name", 100), email(email));
        } finally {
            if (password != null) Arrays.fill(password, '\0');
        }
    }

    // Verify credentials and create a server-issued session. Callers cannot choose their user ID.
    public Session login(Role role, String username, char[] password) {
        try {
            required(role, "Role");
            String login = username(username);
            Optional<Credential> credential =
                    role == Role.CUSTOMER
                            ? bank.customerCredential(login)
                            : bank.employeeCredential(login);
            boolean verified =
                    Passwords.verify(password, credential.map(Credential::hash).orElse(dummyHash));
            if (credential.isEmpty() || !verified)
                throw new BankException("Invalid username or password.");
            Session session = new Session(credential.get().id(), role);
            synchronized (credentialChanges) {
                if (role == Role.CUSTOMER && !credential.equals(bank.customerCredential(login)))
                    throw new BankException("Invalid username or password.");
                sessions.add(session);
                return session;
            }
        } finally {
            if (password != null) Arrays.fill(password, '\0');
        }
    }

    public void logout(Session session) {
        sessions.remove(session);
    }

    public boolean isAuthenticated(Session s) {
        return s != null && sessions.contains(s);
    }

    private void authenticated(Session s) {
        if (!isAuthenticated(s)) throw new BankException("Please log in again.");
    }

    private void revokeCustomerSessions(long customerId) {
        sessions.removeIf(s -> s.role == Role.CUSTOMER && s.userId == customerId);
    }

    public void changePassword(Session s, char[] current, char[] replacement) {
        try {
            role(s, Role.CUSTOMER);
            Customer customer = findCustomer(s.userId);
            if (customer.username().startsWith("demo."))
                throw new BankException("Managed demo passwords cannot be changed.");
            String hash = bank.customerCredential(customer.username()).orElseThrow(
                    () -> new BankException("Customer not found.")).hash();
            if (!Passwords.verify(current, hash))
                throw new BankException("Current password is incorrect.");
            String newHash = Passwords.hash(replacement);
            synchronized (credentialChanges) {
                authenticated(s);
                if (!bank.changeCustomerPassword(s.userId, hash, newHash))
                    throw new ConflictException("Your password changed. Sign in and try again.");
                revokeCustomerSessions(s.userId);
            }
        } finally {
            if (current != null) Arrays.fill(current, '\0');
            if (replacement != null) Arrays.fill(replacement, '\0');
        }
    }

    public boolean passwordRecoveryEnabled() {
        return resetMailer != null;
    }

    public void requestPasswordReset(String address) {
        requirePasswordRecovery();
        String recipient = email(address);
        byte[] bytes = new byte[32];
        RESET_RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        if (bank.issuePasswordReset(recipient, resetDigest(token), clock.instant().plus(RESET_LIFETIME)))
            resetMailer.send(recipient, token, RESET_LIFETIME);
    }

    public void resetPassword(String token, char[] replacement) {
        try {
            requirePasswordRecovery();
            var invalid = new BankException("This reset link is invalid or expired. Request a new one.");
            if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw invalid;
            String digest = resetDigest(token);
            if (!bank.passwordResetValid(digest, clock.instant())) throw invalid;
            String hash = Passwords.hash(replacement);
            synchronized (credentialChanges) {
                long customerId = bank.redeemPasswordReset(digest, clock.instant(), hash)
                        .orElseThrow(() -> invalid);
                revokeCustomerSessions(customerId);
            }
        } finally {
            if (replacement != null) Arrays.fill(replacement, '\0');
        }
    }

    private void requirePasswordRecovery() {
        if (!passwordRecoveryEnabled()) throw new BankException("Password recovery is unavailable.");
    }

    private static String resetDigest(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public HelpTicket createTicket(Session s, String subject, String message) {
        role(s, Role.CUSTOMER);
        return bank.createTicket(s.userId, text(subject, "Subject", 120), note(message, "Message"));
    }

    public List<HelpTicket> tickets(Session s) {
        authenticated(s);
        return bank.tickets(s.role == Role.CUSTOMER ? s.userId : null);
    }

    public TicketThread ticket(Session s, long ticketId) {
        authenticated(s);
        return bank.ticket(id(ticketId), s.role == Role.CUSTOMER ? s.userId : null);
    }

    public TicketReply replyToTicket(Session s, long ticketId, String message) {
        role(s, Role.EMPLOYEE);
        return bank.replyToTicket(id(ticketId), s.userId, note(message, "Reply"));
    }

    public HelpTicket setTicketStatus(Session s, long ticketId, TicketStatus status) {
        role(s, Role.EMPLOYEE);
        return bank.setTicketStatus(id(ticketId), required(status, "Ticket status"));
    }

    // Check permissions here so both the browser and console follow the same rules.
    private void role(Session s, Role role) {
        authenticated(s);
        if (s.role != role)
            throw new BankException("This operation requires the " + role + " role.");
    }

    private Account findAccount(long account) {
        return bank.account(id(account)).orElseThrow(() -> new BankException("Account not found."));
    }

    private Customer findCustomer(long customer) {
        return bank.customer(id(customer))
                .orElseThrow(() -> new BankException("Customer not found."));
    }

    // Customers may access their own accounts. Staff access is checked by each employee operation.
    private Account accessible(Session s, long account) {
        authenticated(s);
        Account a = findAccount(account);
        if (s.role == Role.CUSTOMER && a.customerId() != s.userId)
            throw new BankException("You do not own this account.");
        return a;
    }

    private static void active(Account a) {
        if (a.status() != Status.ACTIVE)
            throw new BankException("Account is " + a.status() + ". Contact the bank if frozen.");
    }

    private <T> Outcome<T> outcome(T result, List<String> warnings) {
        return new Outcome<>(result, warnings);
    }

    // Save an employee activity record. If MongoDB fails, return a warning about the missing log.
    private void audit(
            Session s,
            Action action,
            Long account,
            Long customer,
            String details,
            List<String> warnings) {
        try {
            logs.append(
                    new ActivityLog(
                            UUID.randomUUID(),
                            s.userId,
                            action,
                            account,
                            customer,
                            clock.instant(),
                            details));
        } catch (BankException e) {
            warnings.add(
                    "Activity log was not saved ("
                            + action
                            + ", account "
                            + account
                            + "). The completed operation remains committed. Report the audit gap"
                            + " to an employee.");
        }
    }

    // This note follows an already completed banking action. A note failure must not undo that
    // action.
    private void secondaryNote(
            Session s,
            Account a,
            List<String> noteTags,
            String note,
            UUID transaction,
            List<String> warnings) {
        try {
            AccountNote n =
                    new AccountNote(
                            UUID.randomUUID(),
                            a.id(),
                            s.userId,
                            note,
                            clock.instant(),
                            transaction,
                            noteTags,
                            null);
            notes.append(n);
            audit(
                    s,
                    Action.CREATE_NOTE,
                    a.id(),
                    a.customerId(),
                    "Created note " + n.id(),
                    warnings);
        } catch (BankException e) {
            warnings.add(
                    "Required note was not saved for account "
                            + a.id()
                            + "; transaction "
                            + transaction
                            + ". Re-enter the note using Add note. Do not repeat the completed"
                            + " banking operation.");
        }
    }

    // 2. PROFILES AND CUSTOMER ACCOUNTS
    public Employee employeeProfile(Session s) {
        role(s, Role.EMPLOYEE);
        return bank.employee(s.userId).orElseThrow(() -> new BankException("Employee not found."));
    }

    public Customer profile(Session s) {
        role(s, Role.CUSTOMER);
        return findCustomer(s.userId);
    }

    public Customer updateProfile(Session s, String name, String email) {
        role(s, Role.CUSTOMER);
        return bank.updateCustomer(s.userId, text(name, "Name", 100), email(email));
    }

    public Account openAccount(Session s, AccountType type) {
        role(s, Role.CUSTOMER);
        return bank.openAccount(s.userId, required(type, "Account type"));
    }

    public List<Account> myAccounts(Session s) {
        role(s, Role.CUSTOMER);
        return bank.accounts(s.userId);
    }

    public Outcome<Account> account(Session s, long account) {
        Account a = accessible(s, account);
        List<String> warnings = new ArrayList<>();
        if (s.role == Role.EMPLOYEE)
            audit(s, Action.VIEW_ACCOUNT, a.id(), a.customerId(), "Viewed account", warnings);
        return outcome(a, warnings);
    }

    public Account closeAccount(Session s, long account) {
        role(s, Role.CUSTOMER);
        Account a = accessible(s, account);
        active(a);
        if (a.balance().signum() != 0)
            throw new BankException("Only a zero-balance active account can be closed.");
        return bank.closeAccount(account, s.userId);
    }

    // 3. CUSTOMER MONEY MOVEMENT
    // Deposits, withdrawals, and transfers share customerMove and the DAO transaction path.
    public List<Transaction> deposit(Session s, long account, BigDecimal value) {
        return customerMove(s, account, null, value, TransactionType.DEPOSIT);
    }

    public List<Transaction> withdraw(Session s, long account, BigDecimal value) {
        return customerMove(s, account, null, value, TransactionType.WITHDRAWAL);
    }

    public List<Transaction> transfer(Session s, long source, long destination, BigDecimal value) {
        return customerMove(s, source, id(destination), value, TransactionType.TRANSFER_OUT);
    }

    private List<Transaction> customerMove(
            Session s, long source, Long target, BigDecimal value, TransactionType type) {
        role(s, Role.CUSTOMER);
        BigDecimal amount = amount(value);
        Account a = accessible(s, source);
        active(a);
        if (Objects.equals(source, target))
            throw new BankException("Source and destination must differ.");
        if (target != null) active(findAccount(target));
        if (type != TransactionType.DEPOSIT && a.balance().compareTo(amount) < 0)
            throw new BankException("Insufficient funds.");
        return bank.move(source, target, amount, type, s.userId, null);
    }

    public Outcome<List<Transaction>> history(Session s, long account, TransactionFilter filter) {
        Account a = accessible(s, account);
        required(filter, "Filter");
        dates(filter.from(), filter.to());
        List<Transaction> result = bank.history(account, filter);
        List<String> warnings = new ArrayList<>();
        if (s.role == Role.EMPLOYEE)
            audit(
                    s,
                    Action.VIEW_HISTORY,
                    account,
                    a.customerId(),
                    "Viewed transaction history",
                    warnings);
        return outcome(result, warnings);
    }

    // 4. EMPLOYEE LOOKUP, WIRES, AND ACCOUNT RESTRICTIONS
    public Outcome<List<Customer>> searchCustomers(Session s, String query) {
        role(s, Role.EMPLOYEE);
        List<Customer> result = bank.searchCustomers(text(query, "Search", 100));
        List<String> warnings = new ArrayList<>();
        audit(s, Action.SEARCH_CUSTOMERS, null, null, "Searched customer directory", warnings);
        return outcome(result, warnings);
    }

    public Outcome<List<Account>> customerAccounts(Session s, long customer) {
        role(s, Role.EMPLOYEE);
        findCustomer(customer);
        List<Account> result = bank.accounts(customer);
        List<String> warnings = new ArrayList<>();
        audit(s, Action.VIEW_CUSTOMER, null, customer, "Viewed customer accounts", warnings);
        for (Account a : result)
            audit(s, Action.VIEW_ACCOUNT, a.id(), customer, "Viewed customer's account", warnings);
        return outcome(result, warnings);
    }

    // Employee wire flow: check role and reason, move the money, then save notes and activity logs.
    // PostgreSQL owns the financial result; MongoDB failures are reported as separate warnings.
    public Outcome<List<Transaction>> wire(
            Session s, long source, long target, BigDecimal value, String reason) {
        role(s, Role.EMPLOYEE);
        String note = Validation.note(reason, "Wire reason/requesting customer");
        BigDecimal amount = amount(value);
        Account from = findAccount(source);
        active(from);
        active(findAccount(target));
        if (source == target) throw new BankException("Source and destination must differ.");
        if (from.balance().compareTo(amount) < 0) throw new BankException("Insufficient funds.");
        List<Transaction> result =
                bank.move(source, target, amount, TransactionType.WIRE_OUT, null, s.userId);
        List<String> warnings = new ArrayList<>();
        secondaryNote(
                s,
                from,
                List.of("wire-transfer", "customer-request"),
                note,
                result.getFirst().id(),
                warnings);
        audit(
                s,
                Action.WIRE_TRANSFER,
                source,
                from.customerId(),
                "Wire operation " + result.getFirst().operationId() + " to account " + target,
                warnings);
        Account to = findAccountAfterCommit(target, warnings);
        audit(
                s,
                Action.WIRE_TRANSFER,
                target,
                to == null ? null : to.customerId(),
                "Incoming wire operation "
                        + result.getFirst().operationId()
                        + " from account "
                        + source,
                warnings);
        return outcome(result, warnings);
    }

    private Account findAccountAfterCommit(long id, List<String> warnings) {
        // No secondary read may disguise an already committed transfer as a failure.
        try {
            return bank.account(id).orElse(null);
        } catch (BankException e) {
            warnings.add(
                    "Wire committed; could not read destination customer for activity metadata.");
            return null;
        }
    }

    public Outcome<Account> changeStatus(Session s, long account, Status status, String reason) {
        role(s, Role.EMPLOYEE);
        String note = Validation.note(reason, "Review reason");
        required(status, "Status");
        Account old = findAccount(account);
        if (!((old.status() == Status.ACTIVE && status == Status.FROZEN)
                || (old.status() == Status.FROZEN && status == Status.ACTIVE)))
            throw new BankException(
                    "Only active accounts can be frozen and frozen accounts unfrozen.");
        Account result = bank.changeStatus(account, status);
        List<String> warnings = new ArrayList<>();
        secondaryNote(
                s,
                result,
                List.of(status == Status.FROZEN ? "account-frozen" : "account-unfrozen"),
                note,
                null,
                warnings);
        audit(
                s,
                status == Status.FROZEN ? Action.FREEZE : Action.UNFREEZE,
                account,
                result.customerId(),
                "Changed status to " + status,
                warnings);
        return outcome(result, warnings);
    }

    // 5. NOTES AND PRIVATE DRAFTS
    // Check note text/tags and make sure an optional linked transaction belongs to this account.
    private AccountNote validatedNote(
            Session s,
            long account,
            UUID noteId,
            String body,
            UUID transaction,
            List<String> tags,
            Instant createdAt) {
        String note = Validation.note(body, "Note");
        List<String> cleanTags = Validation.tags(tags, true);
        if (transaction != null) {
            Transaction linked =
                    bank.transaction(transaction)
                            .orElseThrow(() -> new BankException("Related transaction not found."));
            if (linked.accountId() != account)
                throw new BankException("Related transaction belongs to another account.");
        }
        return new AccountNote(
                noteId, account, s.userId, note, createdAt, transaction, cleanTags, null);
    }

    public Outcome<AccountNote> addNote(
            Session s, long account, String body, UUID transaction, List<String> tags) {
        role(s, Role.EMPLOYEE);
        Account a = findAccount(account);
        AccountNote result =
                validatedNote(
                        s, account, UUID.randomUUID(), body, transaction, tags, clock.instant());
        notes.append(result);
        List<String> warnings = new ArrayList<>();
        audit(
                s,
                Action.CREATE_NOTE,
                account,
                a.customerId(),
                "Created note " + result.id(),
                warnings);
        return outcome(result, warnings);
    }

    // Before changing a draft, check its author and version so one edit cannot overwrite a newer
    // edit.
    private NoteDraft ownedDraft(Session s, UUID draftId, long expectedRevision) {
        role(s, Role.EMPLOYEE);
        required(draftId, "Draft ID");
        id(expectedRevision);
        NoteDraft result =
                notes.draft(draftId).orElseThrow(() -> new BankException("Draft not found."));
        if (result.note().employeeId() != s.userId)
            throw new BankException("You do not own this draft.");
        if (result.revision() != expectedRevision)
            throw new ConflictException("Draft changed. Refresh and try again.");
        return result;
    }

    public List<NoteDraft> drafts(Session s, Long account) {
        role(s, Role.EMPLOYEE);
        if (account != null) findAccount(account);
        return notes.drafts(s.userId, account);
    }

    public Outcome<NoteDraft> createDraft(
            Session s, long account, String body, UUID transaction, List<String> tags) {
        role(s, Role.EMPLOYEE);
        Account a = findAccount(account);
        NoteDraft result =
                new NoteDraft(
                        validatedNote(
                                s,
                                account,
                                UUID.randomUUID(),
                                body,
                                transaction,
                                tags,
                                clock.instant()),
                        1,
                        clock.instant());
        notes.createDraft(result);
        List<String> warnings = new ArrayList<>();
        audit(
                s,
                Action.CREATE_DRAFT,
                account,
                a.customerId(),
                "Created private draft " + result.note().id(),
                warnings);
        return outcome(result, warnings);
    }

    public Outcome<NoteDraft> updateDraft(
            Session s,
            UUID draftId,
            long revision,
            String body,
            UUID transaction,
            List<String> tags) {
        NoteDraft original = ownedDraft(s, draftId, revision);
        Account a = findAccount(original.note().accountId());
        NoteDraft result =
                new NoteDraft(
                        validatedNote(
                                s,
                                a.id(),
                                draftId,
                                body,
                                transaction,
                                tags,
                                original.note().createdAt()),
                        Math.addExact(revision, 1),
                        clock.instant());
        notes.updateDraft(result, revision);
        List<String> warnings = new ArrayList<>();
        audit(
                s,
                Action.UPDATE_DRAFT,
                a.id(),
                a.customerId(),
                "Updated private draft " + draftId + " to revision " + result.revision(),
                warnings);
        return outcome(result, warnings);
    }

    public Outcome<UUID> deleteDraft(Session s, UUID draftId, long revision) {
        NoteDraft original = ownedDraft(s, draftId, revision);
        Account a = findAccount(original.note().accountId());
        notes.deleteDraft(draftId, s.userId, revision);
        List<String> warnings = new ArrayList<>();
        audit(
                s,
                Action.DELETE_DRAFT,
                a.id(),
                a.customerId(),
                "Deleted unpublished private draft " + draftId,
                warnings);
        return outcome(draftId, warnings);
    }

    public Outcome<AccountNote> publishDraft(Session s, UUID draftId, long revision) {
        NoteDraft original = ownedDraft(s, draftId, revision);
        Account a = findAccount(original.note().accountId());
        AccountNote result = notes.publishDraft(draftId, s.userId, revision, clock.instant());
        List<String> warnings = new ArrayList<>();
        audit(
                s,
                Action.CREATE_NOTE,
                a.id(),
                a.customerId(),
                "Published immutable note from draft " + draftId,
                warnings);
        return outcome(result, warnings);
    }

    // Only employees can search notes. A missing account ID means search all accounts.
    // 6. EMPLOYEE NOTE SEARCH AND FLAG REVIEWS
    public Outcome<List<AccountNote>> notes(Session s, Long account, NoteFilter filter) {
        role(s, Role.EMPLOYEE);
        Account a = account == null ? null : findAccount(account);
        required(filter, "Filter");
        dates(filter.from(), filter.to());
        if (filter.author() != null) id(filter.author());
        NoteFilter normalized =
                new NoteFilter(
                        Validation.tags(filter.tags(), false),
                        filter.match(),
                        filter.author(),
                        filter.from(),
                        filter.to());
        List<AccountNote> result = notes.notes(account, normalized);
        List<String> warnings = new ArrayList<>();
        audit(
                s,
                Action.VIEW_NOTES,
                account,
                a == null ? null : a.customerId(),
                account == null
                        ? "Searched published notes across accounts"
                        : "Viewed internal account notes",
                warnings);
        return outcome(result, warnings);
    }

    // Combine starter labels with tags from published notes; private draft labels stay private.
    public List<String> suggestedTags(Session s) {
        role(s, Role.EMPLOYEE);
        Set<String> result =
                new TreeSet<>(
                        List.of(
                                "general",
                                "wire-transfer",
                                "customer-request",
                                "suspicious-activity",
                                "identity-verified",
                                "fraud-review",
                                "account-frozen",
                                "account-unfrozen",
                                "customer-contact",
                                "follow-up-required",
                                "resolved"));
        result.addAll(notes.distinctTags());
        return List.copyOf(result);
    }

    public Outcome<List<Long>> openFlags(Session s) {
        role(s, Role.EMPLOYEE);
        List<Long> result = notes.openFlagAccounts();
        List<String> warnings = new ArrayList<>();
        audit(s, Action.VIEW_FLAGS, null, null, "Viewed open suspicious activity flags", warnings);
        return outcome(result, warnings);
    }

    // Add a new resolution linked to one flag. Never erase the original concern.
    public Outcome<AccountNote> resolveFlag(Session s, UUID noteId, String reason) {
        role(s, Role.EMPLOYEE);
        required(noteId, "Note ID");
        String body = Validation.note(reason, "Resolution");
        AccountNote flag =
                notes.note(noteId).orElseThrow(() -> new BankException("Flag not found."));
        if (!flag.tags().contains("suspicious-activity"))
            throw new BankException("Only suspicious-activity notes can be resolved.");
        Account a = findAccount(flag.accountId());
        AccountNote result =
                new AccountNote(
                        UUID.randomUUID(),
                        a.id(),
                        s.userId,
                        body,
                        clock.instant(),
                        flag.transactionId(),
                        List.of("resolved"),
                        flag.id());
        notes.append(result);
        List<String> warnings = new ArrayList<>();
        audit(
                s,
                Action.RESOLVE_FLAG,
                a.id(),
                a.customerId(),
                "Resolved flag " + flag.id() + " with note " + result.id(),
                warnings);
        return outcome(result, warnings);
    }

    // 7. AUDIT HISTORY
    // Reading logs is an employee action and creates its own audit record.
    public Outcome<List<ActivityLog>> logs(Session s, long account, LogFilter filter) {
        role(s, Role.EMPLOYEE);
        Account a = findAccount(account);
        required(filter, "Filter");
        dates(filter.from(), filter.to());
        if (filter.employee() != null) id(filter.employee());
        List<ActivityLog> result = logs.logs(account, filter);
        List<String> warnings = new ArrayList<>();
        audit(s, Action.VIEW_LOGS, account, a.customerId(), "Viewed activity logs", warnings);
        return outcome(result, warnings);
    }
}
