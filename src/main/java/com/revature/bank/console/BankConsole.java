package com.revature.bank.console;

import com.revature.bank.model.Models.*;
import com.revature.bank.service.*;
import com.revature.bank.service.BankService.Session;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Presentation only: collects values, delegates to services and renders results. */
public final class BankConsole {
    private final BankService bank;
    private final Input in;

    public BankConsole(BankService bank, Input in) {
        this.bank = bank;
        this.in = in;
    }

    // Start the text-based interface and keep offering menus until the user exits.
    public void run() {
        System.out.println("Welcome to Revature Bank. All money is USD; timestamps are UTC.");
        try {
            while (true) {
                System.out.println(
                        "\n1 Register customer | 2 Customer login | 3 Employee login"
                                + (bank.passwordRecoveryEnabled() ? " | 4 Forgot customer password" : "")
                                + " | 0 Exit");
                try {
                    switch (in.line("Choose")) {
                        case "1" -> register();
                        case "2" -> login(Role.CUSTOMER);
                        case "3" -> login(Role.EMPLOYEE);
                        case "4" -> {
                            bank.requestPasswordReset(in.line("Customer email"));
                            System.out.println("If the email matches a customer account, a reset link will be sent. Open it in the web app.");
                        }
                        case "0" -> {
                            return;
                        }
                        default -> System.out.println("Choose one of the listed options.");
                    }
                } catch (BankException | IllegalArgumentException e) {
                    error(e);
                }
            }
        } catch (Input.End e) {
            System.out.println("\nGoodbye.");
        }
    }

    private void register() {
        String username = in.line("Username"),
                name = in.line("Full name"),
                email = in.line("Email");
        show(bank.register(username, in.password(), name, email));
        System.out.println("Registered. You can now log in.");
    }

    // Show only the selected role's menu. finally signs the session out even after EOF.
    private void login(Role role) {
        Session s = bank.login(role, in.line("Username"), in.password());
        try {
            while (true) {
                System.out.println(
                        role == Role.CUSTOMER
                                ? "\n"
                                        + "1 Profile | 2 Update profile | 3 Open account | 4 My"
                                        + " accounts | 5 Balance | 6 Close account\n"
                                        + "7 Deposit | 8 Withdraw | 9 Transfer | 10 History\n"
                                        + "11 Create help ticket | 12 My tickets | 13 View ticket"
                                        + " | 14 Change password | 0 Logout"
                                : "\n"
                                        + "1 Search customers | 2 Customer accounts | 3 Account"
                                        + " balance | 4 History | 5 Wire transfer\n"
                                        + "6 Freeze | 7 Unfreeze | 8 Add note | 9 View notes | 10"
                                        + " Open suspicious flags\n"
                                        + "11 Resolve flag | 12 Activity logs\n"
                                        + "13 My drafts | 14 Create draft | 15 Edit draft | 16"
                                        + " Publish draft | 17 Delete draft\n"
                                        + "18 Help tickets | 19 View ticket | 20 Reply to ticket"
                                        + " | 21 Set ticket status | 0 Logout");
                String option = in.line("Choose");
                if (option.equals("0")) return;
                try {
                    if (role == Role.CUSTOMER) customer(s, option);
                    else employee(s, option);
                    if (!bank.isAuthenticated(s)) return;
                } catch (BankException | IllegalArgumentException | DateTimeException e) {
                    error(e);
                }
            }
        } finally {
            bank.logout(s);
        }
    }

    // Match a customer menu choice to a service call; this class does not run database queries.
    private void customer(Session s, String option) {
        switch (option) {
            case "1" -> show(bank.profile(s));
            case "2" -> show(bank.updateProfile(s, in.line("Full name"), in.line("Email")));
            case "3" ->
                    show(
                            bank.openAccount(
                                    s, in.choice("Type CHECKING / SAVINGS", AccountType.class)));
            case "4" -> show(bank.myAccounts(s));
            case "5" -> show(bank.account(s, in.id("Account ID")));
            case "6" -> show(bank.closeAccount(s, in.id("Account ID")));
            case "7" -> show(bank.deposit(s, in.id("Account ID"), money()));
            case "8" -> show(bank.withdraw(s, in.id("Account ID"), money()));
            case "9" ->
                    show(
                            bank.transfer(
                                    s,
                                    in.id("Source account ID"),
                                    in.id("Destination account ID"),
                                    money()));
            case "10" -> history(s);
            case "11" -> show(bank.createTicket(s, in.line("Subject"), in.line("Message")));
            case "12" -> show(bank.tickets(s));
            case "13" -> show(bank.ticket(s, in.id("Ticket ID")));
            case "14" -> {
                char[] current = in.password("Current password");
                try {
                    bank.changePassword(s, current, in.password("New password (12–128 characters)"));
                    System.out.println("Password changed. Sign in again.");
                } finally {
                    Arrays.fill(current, '\0');
                }
            }
            default -> System.out.println("Choose one of the listed options.");
        }
    }

    // Employee menu choices use the same backend rules as the employee website.
    private void employee(Session s, String option) {
        switch (option) {
            case "1" -> show(bank.searchCustomers(s, in.line("Search username, name or email")));
            case "2" -> show(bank.customerAccounts(s, in.id("Customer ID")));
            case "3" -> show(bank.account(s, in.id("Account ID")));
            case "4" -> history(s);
            case "5" ->
                    show(
                            bank.wire(
                                    s,
                                    in.id("Source account ID"),
                                    in.id("Destination account ID"),
                                    money(),
                                    in.line("Required reason and requesting customer")));
            case "6" ->
                    show(
                            bank.changeStatus(
                                    s,
                                    in.id("Account ID"),
                                    Status.FROZEN,
                                    in.line("Required freeze reason")));
            case "7" ->
                    show(
                            bank.changeStatus(
                                    s,
                                    in.id("Account ID"),
                                    Status.ACTIVE,
                                    in.line("Required review outcome")));
            case "8" -> note(s);
            case "9" -> {
                Long account = optionalId("Account ID (blank=all accounts)");
                String tagText = in.line("Filter tags, comma-separated (blank=all)");
                TagMatch match = in.choice("Match ANY or ALL tags", TagMatch.class);
                Long author = optionalId("Author employee ID (blank=all)");
                show(
                        bank.notes(
                                s,
                                account,
                                new NoteFilter(
                                        parseTags(tagText),
                                        match,
                                        author,
                                        date("From"),
                                        date("To"))));
            }
            case "10" -> show(bank.openFlags(s));
            case "11" ->
                    show(
                            bank.resolveFlag(
                                    s,
                                    UUID.fromString(in.line("Suspicious note UUID")),
                                    in.line("Resolution explanation")));
            case "12" -> {
                long id = in.id("Account ID");
                Long employee = optionalId("Employee ID (blank=all)");
                Action action =
                        optionalEnum(
                                "Action " + Arrays.toString(Action.values()) + " (blank=all)",
                                Action.class);
                show(bank.logs(s, id, new LogFilter(employee, action, date("From"), date("To"))));
            }
            case "13" -> show(bank.drafts(s, null));
            case "14" -> draft(s, false);
            case "15" -> draft(s, true);
            case "16" ->
                    show(
                            bank.publishDraft(
                                    s,
                                    UUID.fromString(in.line("Draft UUID")),
                                    in.id("Current draft revision")));
            case "18" -> show(bank.tickets(s));
            case "19" -> show(bank.ticket(s, in.id("Ticket ID")));
            case "20" -> show(bank.replyToTicket(s, in.id("Ticket ID"), in.line("Reply")));
            case "21" -> show(bank.setTicketStatus(s, in.id("Ticket ID"),
                    in.choice("Status OPEN / CLOSED", TicketStatus.class)));
            case "17" -> {
                UUID draft = UUID.fromString(in.line("Draft UUID"));
                long revision = in.id("Current draft revision");
                if (in.line("Delete this unpublished draft? Type DELETE to confirm")
                        .equals("DELETE")) show(bank.deleteDraft(s, draft, revision));
                else System.out.println("Draft kept.");
            }
            default -> System.out.println("Choose one of the listed options.");
        }
    }

    // Create or edit an unpublished working copy. The revision detects a stale edit.
    private void draft(Session s, boolean edit) {
        UUID draft = edit ? UUID.fromString(in.line("Draft UUID")) : null;
        long revision = edit ? in.id("Current draft revision") : 0;
        long account = edit ? 0 : in.id("Account ID");
        String body = in.line("Draft text");
        String transaction = in.line("Related transaction UUID (blank=none)");
        System.out.println("Suggested / existing tags: " + bank.suggestedTags(s));
        String tags = in.line("One or more tags, comma-separated");
        UUID related = transaction.isBlank() ? null : UUID.fromString(transaction);
        List<String> clean =
                tags.isBlank()
                        ? List.of()
                        : Arrays.stream(tags.split(",", -1)).map(String::strip).toList();
        show(
                edit
                        ? bank.updateDraft(s, draft, revision, body, related, clean)
                        : bank.createDraft(s, account, body, related, clean));
    }

    // Collect a permanent note and one or more labels. The service normalizes the tags.
    private void note(Session s) {
        long account = in.id("Account ID");
        String body = in.line("Note (corrections must be added as new notes)");
        String transaction = in.line("Related transaction UUID (blank=none)");
        System.out.println("Suggested / existing tags: " + bank.suggestedTags(s));
        String tags = in.line("One or more tags, comma-separated");
        show(
                bank.addNote(
                        s,
                        account,
                        body,
                        transaction.isBlank() ? null : UUID.fromString(transaction),
                        tags.isBlank()
                                ? List.of()
                                : Arrays.stream(tags.split(",", -1)).map(String::strip).toList()));
    }

    private List<String> parseTags(String value) {
        return value.isBlank() ? List.of() : Arrays.asList(value.split(",", -1));
    }

    private void history(Session s) {
        long id = in.id("Account ID");
        TransactionType type =
                optionalEnum(
                        "Type " + Arrays.toString(TransactionType.values()) + " (blank=all)",
                        TransactionType.class);
        show(bank.history(s, id, new TransactionFilter(type, date("From"), date("To"))));
    }

    private BigDecimal money() {
        return new BigDecimal(in.line("Amount USD"));
    }

    private Instant date(String prompt) {
        String value =
                in.line(prompt + " UTC instant, e.g. 2026-11-03T00:00:00Z (blank=unbounded)");
        return value.isBlank() ? null : Instant.parse(value);
    }

    private Long optionalId(String prompt) {
        String value = in.line(prompt);
        return value.isBlank() ? null : Long.valueOf(value);
    }

    private <T extends Enum<T>> T optionalEnum(String prompt, Class<T> type) {
        String value = in.line(prompt);
        return value.isBlank() ? null : Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
    }

    private void error(Exception e) {
        System.out.println(
                "Error: "
                        + (e instanceof BankException
                                ? e.getMessage()
                                : "Invalid input. Check IDs, decimal amount, tags or UTC"
                                        + " timestamp and try again."));
    }

    // Unwrap results, print any secondary-database warnings, and display each record.
    private void show(Object value) {
        if (value instanceof Outcome<?> result) {
            show(result.value());
            result.warnings().forEach(w -> System.out.println("WARNING: " + w));
        } else if (value instanceof List<?> list) {
            if (list.isEmpty()) System.out.println("No matching records.");
            else list.forEach(this::show);
        } else if (value instanceof Account a) {
            System.out.printf(
                    "Account %d | %s | %s | Balance USD %s | Customer %d%n",
                    a.id(), a.type(), a.status(), a.balance().toPlainString(), a.customerId());
            if (a.status() == Status.FROZEN)
                System.out.println(
                        "This account is frozen. Contact the bank to complete a review before"
                                + " moving money.");
        } else System.out.println(value);
    }
}
