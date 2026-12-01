package com.revature.bank.dao;

import com.revature.bank.model.Models.*;
import com.revature.bank.service.BankException;

import java.math.BigDecimal;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Prepared-statement DAO. Every write unit owns its connection and transaction. */
public final class JdbcBankingDao implements BankingDao {
    private final String url, user, password;

    public JdbcBankingDao(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    // T is the result type. Work receives the connection for one database task.
    @FunctionalInterface
    private interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    // A row mapper turns the current ResultSet row into a model value of type T.
    @FunctionalInterface
    private interface Row<T> {
        T read(ResultSet r) throws SQLException;
    }

    // 1. CONNECTIONS AND TRANSACTIONS
    // Connection details come from configuration, not from a user form.
    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    // Open a database connection for this task. try-with-resources closes it even after an error.
    private <T> T read(Work<T> work) {
        try (var c = connect()) {
            return work.run(c);
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    // Treat all SQL work in this task as one unit: save everything together, or roll it back
    // together.
    private <T> T write(Work<T> work) {
        return read(
                c -> {
                    c.setAutoCommit(false);
                    try {
                        T result = work.run(c);
                        c.commit();
                        return result;
                    } catch (SQLException | RuntimeException e) {
                        try {
                            c.rollback();
                        } catch (SQLException rollback) {
                            e.addSuppressed(rollback);
                        }
                        throw e;
                    }
                });
    }

    private BankException failure(SQLException e) {
        String message =
                switch (Objects.toString(e.getSQLState(), "")) {
                    case "23505" -> "That username or email is already registered.";
                    case "23503" -> "A referenced customer, employee or account does not exist.";
                    case "23514", "22003" -> "The operation violates a balance or data limit.";
                    case "40001", "40P01" ->
                            "Concurrent operation conflict. No changes committed; retry the"
                                    + " operation.";
                    default ->
                            "Banking database operation failed. Check connectivity; for an"
                                    + " uncertain commit, review history before retrying money"
                                    + " movement.";
                };
        return new BankException(message, e);
    }

    // 2. SQL HELPERS
    // Bind values to ? placeholders so input is treated as data rather than SQL code.
    private static void bind(PreparedStatement s, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
    }

    private static <T> List<T> query(Connection c, String sql, Row<T> row, Object... args)
            throws SQLException {
        try (var s = c.prepareStatement(sql)) {
            bind(s, args);
            try (var r = s.executeQuery()) {
                List<T> result = new ArrayList<>();
                while (r.next()) result.add(row.read(r));
                return List.copyOf(result);
            }
        }
    }

    private static <T> T one(Connection c, String sql, Row<T> row, Object... args)
            throws SQLException {
        return query(c, sql, row, args).stream()
                .findFirst()
                .orElseThrow(() -> new BankException("Record not found."));
    }

    private static void execute(Connection c, String sql, Object... args) throws SQLException {
        try (var s = c.prepareStatement(sql)) {
            bind(s, args);
            s.executeUpdate();
        }
    }

    // 3. ROW MAPPING
    // Convert database column values into the model records used by the rest of the app.
    private static Customer customerRow(ResultSet r) throws SQLException {
        return new Customer(
                r.getLong("id"),
                r.getString("username"),
                r.getString("name"),
                r.getString("email"));
    }

    private static Account accountRow(ResultSet r) throws SQLException {
        return new Account(
                r.getLong("id"),
                r.getLong("customer_id"),
                AccountType.valueOf(r.getString("type")),
                Status.valueOf(r.getString("status")),
                r.getBigDecimal("balance"));
    }

    private static Transaction transactionRow(ResultSet r) throws SQLException {
        return new Transaction(
                r.getObject("id", UUID.class),
                r.getObject("operation_id", UUID.class),
                r.getLong("account_id"),
                r.getObject("counterparty_account_id", Long.class),
                TransactionType.valueOf(r.getString("type")),
                r.getBigDecimal("amount"),
                r.getBigDecimal("resulting_balance"),
                r.getTimestamp("created_at").toInstant(),
                r.getObject("initiated_by_employee_id", Long.class));
    }

    // 4. SCHEMA AND USER RECORDS
    // Execute the bundled additive schema in a transaction. Existing banking records are retained.
    public void initializeSchema() {
        try (var in = JdbcBankingDao.class.getResourceAsStream("/db/schema.sql")) {
            if (in == null) throw new BankException("Schema resource is missing.");
            String ddl = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            write(
                    c -> {
                        try (var s = c.createStatement()) {
                            s.execute(ddl);
                        }
                        return null;
                    });
        } catch (java.io.IOException e) {
            throw new BankException("Cannot read schema.", e);
        }
    }

    @Override
    public void updateCustomerPassword(long id, String hash) {
        write(
                c ->
                        one(
                                c,
                                "UPDATE customers SET password_hash=?, reset_digest=NULL, reset_expires_at=NULL WHERE id=? RETURNING id",
                                r -> r.getLong(1),
                                hash,
                                id));
    }

    @Override
    public void updateEmployeePassword(long id, String hash) {
        write(
                c ->
                        one(
                                c,
                                "UPDATE employees SET password_hash=? WHERE id=? RETURNING id",
                                r -> r.getLong(1),
                                hash,
                                id));
    }

    @Override
    public Customer createCustomer(String username, String hash, String name, String email) {
        return write(
                c ->
                        one(
                                c,
                                "INSERT INTO customers(username,password_hash,name,email) VALUES"
                                        + " (?,?,?,?) RETURNING *",
                                JdbcBankingDao::customerRow,
                                username,
                                hash,
                                name,
                                email));
    }

    private Optional<Credential> credential(String table, String username) {
        return read(
                c ->
                        query(
                                        c,
                                        "SELECT id,password_hash FROM "
                                                + table
                                                + " WHERE username=?",
                                        r -> new Credential(r.getLong(1), r.getString(2)),
                                        username)
                                .stream()
                                .findFirst());
    }

    @Override
    public Optional<Credential> customerCredential(String username) {
        return credential("customers", username);
    }

    @Override
    public Optional<Credential> employeeCredential(String username) {
        return credential("employees", username);
    }

    @Override
    public Optional<Employee> employee(long id) {
        return read(
                c ->
                        query(
                                        c,
                                        "SELECT id,username,name FROM employees WHERE id=?",
                                        r ->
                                                new Employee(
                                                        r.getLong(1),
                                                        r.getString(2),
                                                        r.getString(3)),
                                        id)
                                .stream()
                                .findFirst());
    }

    @Override
    public Employee createEmployee(String username, String hash, String name) {
        return write(
                c ->
                        one(
                                c,
                                "INSERT INTO employees(username,password_hash,name) VALUES (?,?,?)"
                                        + " RETURNING id,username,name",
                                r -> new Employee(r.getLong(1), r.getString(2), r.getString(3)),
                                username,
                                hash,
                                name));
    }

    @Override
    public Optional<Customer> customer(long id) {
        return read(
                c ->
                        query(
                                        c,
                                        "SELECT * FROM customers WHERE id=?",
                                        JdbcBankingDao::customerRow,
                                        id)
                                .stream()
                                .findFirst());
    }

    @Override
    public List<Customer> searchCustomers(String query) {
        // strpos treats user input literally, including '%' and '_'.
        return read(
                c ->
                        query(
                                c,
                                "SELECT * FROM customers WHERE strpos(lower(username),?)>0 OR"
                                    + " strpos(lower(name),?)>0 OR strpos(lower(email),?)>0 ORDER"
                                    + " BY id",
                                JdbcBankingDao::customerRow,
                                query.toLowerCase(Locale.ROOT),
                                query.toLowerCase(Locale.ROOT),
                                query.toLowerCase(Locale.ROOT)));
    }

    @Override
    public Customer updateCustomer(long id, String name, String email) {
        return write(
                c ->
                        one(
                                c,
                                """
                                UPDATE customers SET name=?, email=?,
                                    reset_digest=CASE WHEN email=? THEN reset_digest END,
                                    reset_expires_at=CASE WHEN email=? THEN reset_expires_at END
                                WHERE id=? RETURNING *
                                """,
                                JdbcBankingDao::customerRow,
                                name,
                                email,
                                email,
                                email,
                                id));
    }

    @Override
    public boolean changeCustomerPassword(long id, String currentHash, String newHash) {
        return write(c -> !query(c, """
                UPDATE customers SET password_hash=?, reset_digest=NULL, reset_expires_at=NULL
                WHERE id=? AND password_hash=? AND username NOT LIKE 'demo.%' RETURNING id
                """, r -> r.getLong(1), newHash, id, currentHash).isEmpty());
    }

    @Override
    public boolean issuePasswordReset(String email, String digest, Instant expiresAt) {
        return write(c -> !query(c, """
                UPDATE customers SET reset_digest=?, reset_expires_at=?
                WHERE email=? AND username NOT LIKE 'demo.%' RETURNING id
                """, r -> r.getLong(1), digest, Timestamp.from(expiresAt), email).isEmpty());
    }

    @Override
    public boolean passwordResetValid(String digest, Instant now) {
        return read(c -> !query(c, """
                SELECT id FROM customers WHERE reset_digest=? AND reset_expires_at>?
                """, r -> r.getLong(1), digest, Timestamp.from(now)).isEmpty());
    }

    @Override
    public Optional<Long> redeemPasswordReset(String digest, Instant now, String newHash) {
        return write(c -> query(c, """
                UPDATE customers SET password_hash=?, reset_digest=NULL, reset_expires_at=NULL
                WHERE reset_digest=? AND reset_expires_at>? RETURNING id
                """, r -> r.getLong(1), newHash, digest, Timestamp.from(now)).stream().findFirst());
    }

    private static HelpTicket ticketRow(ResultSet r) throws SQLException {
        return new HelpTicket(r.getLong("id"), r.getLong("customer_id"), r.getString("subject"),
                TicketStatus.valueOf(r.getString("status")), r.getTimestamp("created_at").toInstant());
    }

    private static TicketReply replyRow(ResultSet r) throws SQLException {
        return new TicketReply(r.getLong("employee_id"), r.getString("message"),
                r.getTimestamp("created_at").toInstant());
    }

    @Override
    public HelpTicket createTicket(long customerId, String subject, String message) {
        return write(c -> one(c, """
                INSERT INTO help_tickets(customer_id, subject, message) VALUES (?, ?, ?) RETURNING *
                """, JdbcBankingDao::ticketRow, customerId, subject, message));
    }

    @Override
    public List<HelpTicket> tickets(Long customerId) {
        return read(c -> customerId == null
                ? query(c, "SELECT * FROM help_tickets ORDER BY id DESC", JdbcBankingDao::ticketRow)
                : query(c, "SELECT * FROM help_tickets WHERE customer_id=? ORDER BY id DESC",
                        JdbcBankingDao::ticketRow, customerId));
    }

    @Override
    public TicketThread ticket(long ticketId, Long customerId) {
        return read(c -> {
            String sql = "SELECT * FROM help_tickets WHERE id=?";
            Row<TicketThread> row = r -> new TicketThread(ticketRow(r), r.getString("message"), List.of());
            TicketThread ticket = customerId == null
                    ? one(c, sql, row, ticketId)
                    : one(c, sql + " AND customer_id=?", row, ticketId, customerId);
            var replies = query(c, "SELECT * FROM help_ticket_replies WHERE ticket_id=? ORDER BY id",
                    JdbcBankingDao::replyRow, ticketId);
            return new TicketThread(ticket.ticket(), ticket.message(), replies);
        });
    }

    @Override
    public TicketReply replyToTicket(long ticketId, long employeeId, String message) {
        return write(c -> {
            var ticket = one(c, "SELECT * FROM help_tickets WHERE id=? FOR UPDATE",
                    JdbcBankingDao::ticketRow, ticketId);
            if (ticket.status() == TicketStatus.CLOSED)
                throw new BankException("Reopen this ticket before replying.");
            return one(c, """
                    INSERT INTO help_ticket_replies(ticket_id, employee_id, message)
                    VALUES (?, ?, ?) RETURNING *
                    """, JdbcBankingDao::replyRow, ticketId, employeeId, message);
        });
    }

    @Override
    public HelpTicket setTicketStatus(long ticketId, TicketStatus status) {
        return write(c -> one(c, "UPDATE help_tickets SET status=? WHERE id=? RETURNING *",
                JdbcBankingDao::ticketRow, status.name(), ticketId));
    }

    @Override
    // 5. ACCOUNTS
    // New accounts start with the database's zero balance and ACTIVE status defaults.
    public Account openAccount(long customerId, AccountType type) {
        return write(
                c ->
                        one(
                                c,
                                "INSERT INTO accounts(customer_id,type) VALUES (?,?) RETURNING *",
                                JdbcBankingDao::accountRow,
                                customerId,
                                type.name()));
    }

    @Override
    public Optional<Account> account(long id) {
        return read(
                c ->
                        query(
                                        c,
                                        "SELECT * FROM accounts WHERE id=?",
                                        JdbcBankingDao::accountRow,
                                        id)
                                .stream()
                                .findFirst());
    }

    @Override
    public List<Account> accounts(long customerId) {
        return read(
                c ->
                        query(
                                c,
                                "SELECT * FROM accounts WHERE customer_id=? ORDER BY id",
                                JdbcBankingDao::accountRow,
                                customerId));
    }

    // Lock this account row until the transaction ends so another transfer cannot change it
    // mid-check.
    private Account locked(Connection c, long id) throws SQLException {
        return one(
                c, "SELECT * FROM accounts WHERE id=? FOR UPDATE", JdbcBankingDao::accountRow, id);
    }

    private static void active(Account a) {
        if (a.status() != Status.ACTIVE)
            throw new BankException(
                    "Account " + a.id() + " is " + a.status() + ". Contact the bank if frozen.");
    }

    @Override
    public Account closeAccount(long id, long customerId) {
        return write(
                c -> {
                    Account a = locked(c, id);
                    if (a.customerId() != customerId)
                        throw new BankException("You do not own this account.");
                    active(a);
                    if (a.balance().signum() != 0)
                        throw new BankException(
                                "Only a zero-balance active account can be closed.");
                    return one(
                            c,
                            "UPDATE accounts SET status='CLOSED' WHERE id=? RETURNING *",
                            JdbcBankingDao::accountRow,
                            id);
                });
    }

    @Override
    public Account changeStatus(long id, Status status) {
        return write(
                c -> {
                    Account a = locked(c, id);
                    if (!((a.status() == Status.ACTIVE && status == Status.FROZEN)
                            || (a.status() == Status.FROZEN && status == Status.ACTIVE)))
                        throw new BankException(
                                "Only active accounts can be frozen and frozen accounts unfrozen.");
                    return one(
                            c,
                            "UPDATE accounts SET status=? WHERE id=? RETURNING *",
                            JdbcBankingDao::accountRow,
                            status.name(),
                            id);
                });
    }

    @Override
    // Handle deposits, withdrawals, and transfers using the same transaction-safe path.
    // 6. MONEY MOVEMENT
    // Lock the affected rows, recheck the rules, then save both sides using one connection.
    public List<Transaction> move(
            long source,
            Long destination,
            BigDecimal amount,
            TransactionType type,
            Long customerId,
            Long employeeId) {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2)
            throw new BankException("Amount must be positive with at most two decimal places.");
        boolean wire = type == TransactionType.WIRE_OUT;
        boolean transfer = type == TransactionType.TRANSFER_OUT || wire;
        if (type != TransactionType.DEPOSIT && type != TransactionType.WITHDRAWAL && !transfer)
            throw new BankException("Invalid money operation.");
        if (transfer != (destination != null) || Objects.equals(destination, source))
            throw new BankException("Transfer needs two different accounts.");
        if ((wire && (employeeId == null || customerId != null))
                || (!wire && (customerId == null || employeeId != null)))
            throw new BankException("Invalid operation authority.");
        return write(
                c -> {
                    // Always lock the smaller account ID first, even for transfers in the other
                    // direction.
                    // Deterministic order prevents opposite-direction transfer deadlocks.
                    Map<Long, Account> locked = new HashMap<>();
                    if (destination != null) {
                        long first = Math.min(source, destination),
                                second = Math.max(source, destination);
                        locked.put(first, locked(c, first));
                        locked.put(second, locked(c, second));
                    } else locked.put(source, locked(c, source));
                    Account from = locked.get(source);
                    active(from);
                    if (customerId != null && from.customerId() != customerId)
                        throw new BankException("You do not own the source account.");
                    if (destination != null) active(locked.get(destination));
                    BigDecimal balance =
                            type == TransactionType.DEPOSIT
                                    ? from.balance().add(amount)
                                    : from.balance().subtract(amount);
                    if (balance.signum() < 0) throw new BankException("Insufficient funds.");
                    UUID operation = UUID.randomUUID();
                    List<Transaction> result = new ArrayList<>();
                    result.add(
                            record(
                                    c,
                                    source,
                                    destination,
                                    amount,
                                    balance,
                                    type,
                                    operation,
                                    employeeId));
                    if (destination != null) {
                        var target = locked.get(destination);
                        result.add(
                                record(
                                        c,
                                        destination,
                                        source,
                                        amount,
                                        target.balance().add(amount),
                                        wire
                                                ? TransactionType.WIRE_IN
                                                : TransactionType.TRANSFER_IN,
                                        operation,
                                        employeeId));
                    }
                    return List.copyOf(result);
                });
    }

    // Update one balance and insert its ledger row on the caller's transaction connection.
    private Transaction record(
            Connection c,
            long account,
            Long other,
            BigDecimal amount,
            BigDecimal balance,
            TransactionType type,
            UUID operation,
            Long employee)
            throws SQLException {
        execute(c, "UPDATE accounts SET balance=? WHERE id=?", balance, account);
        return one(
                c,
                "INSERT INTO"
                    + " transactions(id,operation_id,account_id,counterparty_account_id,type,amount,resulting_balance,initiated_by_employee_id)"
                    + " VALUES (?,?,?,?,?,?,?,?) RETURNING *",
                JdbcBankingDao::transactionRow,
                UUID.randomUUID(),
                operation,
                account,
                other,
                type.name(),
                amount,
                balance,
                employee);
    }

    @Override
    // 7. HISTORY
    // Apply optional type/date filters using parameters and return newest transactions first.
    public List<Transaction> history(long account, TransactionFilter filter) {
        return read(
                c -> {
                    StringBuilder sql =
                            new StringBuilder("SELECT * FROM transactions WHERE account_id=?");
                    List<Object> args = new ArrayList<>();
                    args.add(account);
                    if (filter.type() != null) {
                        sql.append(" AND type=?");
                        args.add(filter.type().name());
                    }
                    if (filter.from() != null) {
                        sql.append(" AND created_at>=?");
                        args.add(Timestamp.from(filter.from()));
                    }
                    if (filter.to() != null) {
                        sql.append(" AND created_at<=?");
                        args.add(Timestamp.from(filter.to()));
                    }
                    sql.append(" ORDER BY created_at DESC,id");
                    return query(c, sql.toString(), JdbcBankingDao::transactionRow, args.toArray());
                });
    }

    @Override
    public Optional<Transaction> transaction(UUID id) {
        return read(
                c ->
                        query(
                                        c,
                                        "SELECT * FROM transactions WHERE id=?",
                                        JdbcBankingDao::transactionRow,
                                        id)
                                .stream()
                                .findFirst());
    }
}
