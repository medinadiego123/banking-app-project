package com.revature.bank.web;

import com.revature.bank.dao.BankingDao;
import com.revature.bank.model.Models.*;
import com.revature.bank.service.*;

import java.math.BigDecimal;
import java.util.List;

/** Public, fictional fixtures enabled only by the explicit --web-demo command. */
public final class DemoData implements AutoCloseable {
    private final BankService service;
    private final char[] password;
    private boolean closed;

    private DemoData(BankService service, char[] password) {
        this.service = service;
        this.password = password.clone();
    }

    // Generate a credential in memory so the demo buttons do not need a password in JavaScript.
    public static char[] randomPassword() {
        byte[] random = new byte[32];
        new java.security.SecureRandom().nextBytes(random);
        try {
            return java.util.Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(random)
                    .toCharArray();
        } finally {
            java.util.Arrays.fill(random, (byte) 0);
        }
    }

    // The server logs in a fictional identity and keeps its credential out of the browser.
    public synchronized BankService.Session login(Role role) {
        if (closed) throw new BankException("Demo access has ended.");
        return service.login(
                Validation.required(role, "Role"),
                role == Role.CUSTOMER ? "demo.alex" : "demo.employee",
                password.clone());
    }

    @Override
    public synchronized void close() {
        java.util.Arrays.fill(password, '\0');
        closed = true;
    }

    /** Invoked only by trusted, explicit public-demo bootstrap. Existing demo passwords rotate. */
    // Create fictional accounts/data on first use. Existing demo balances are preserved.
    public static DemoData seed(BankingDao dao, BankService service, char[] secret) {
        DemoData access = new DemoData(service, secret);
        try {
            // Validate before changing any existing fixture credentials.
            Passwords.hash(secret);
            boolean fresh = dao.customerCredential("demo.alex").isEmpty();
            var alexIdentity = dao.customerCredential("demo.alex");
            if (alexIdentity.isEmpty())
                dao.createCustomer(
                        "demo.alex", Passwords.hash(secret), "Alex Morgan", "alex@demo.example");
            else dao.updateCustomerPassword(alexIdentity.get().id(), Passwords.hash(secret));
            var jamieIdentity = dao.customerCredential("demo.jamie");
            if (jamieIdentity.isEmpty())
                dao.createCustomer(
                        "demo.jamie", Passwords.hash(secret), "Jamie Chen", "jamie@demo.example");
            else dao.updateCustomerPassword(jamieIdentity.get().id(), Passwords.hash(secret));
            var employeeIdentity = dao.employeeCredential("demo.employee");
            if (employeeIdentity.isEmpty())
                dao.createEmployee("demo.employee", Passwords.hash(secret), "Jordan Ellis");
            else dao.updateEmployeePassword(employeeIdentity.get().id(), Passwords.hash(secret));
            if (fresh) seedAccounts(service, secret);
            return access;
        } catch (RuntimeException e) {
            access.close();
            throw e;
        } finally {
            java.util.Arrays.fill(secret, '\0');
        }
    }

    private static void seedAccounts(BankService service, char[] secret) {
        var alex = service.login(Role.CUSTOMER, "demo.alex", secret.clone());
        var jamie = service.login(Role.CUSTOMER, "demo.jamie", secret.clone());
        var employee = service.login(Role.EMPLOYEE, "demo.employee", secret.clone());
        try {
            var checking = service.openAccount(alex, AccountType.CHECKING);
            var savings = service.openAccount(alex, AccountType.SAVINGS);
            var recipient = service.openAccount(jamie, AccountType.CHECKING);
            service.deposit(alex, checking.id(), new BigDecimal("8240.00"));
            service.deposit(alex, savings.id(), new BigDecimal("12500.00"));
            service.transfer(alex, checking.id(), savings.id(), new BigDecimal("1000.00"));
            service.withdraw(alex, checking.id(), new BigDecimal("124.50"));
            service.deposit(alex, checking.id(), new BigDecimal("3250.00"));
            service.transfer(alex, checking.id(), recipient.id(), new BigDecimal("450.00"));
            service.withdraw(alex, checking.id(), new BigDecimal("89.90"));
            service.addNote(
                    employee,
                    checking.id(),
                    "Customer confirmed their contact details. Preferred contact: email.",
                    null,
                    List.of("verified", "customer-contact"));
            service.addNote(
                    employee,
                    recipient.id(),
                    "Review the recent transfer with the customer before completing the account"
                            + " review.",
                    null,
                    List.of("review", "suspicious-activity"));
        } finally {
            service.logout(alex);
            service.logout(jamie);
            service.logout(employee);
        }
    }
}
