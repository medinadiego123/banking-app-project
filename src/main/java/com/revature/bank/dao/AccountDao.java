package com.revature.bank.dao;

import com.revature.bank.model.Models.*;

import java.util.*;

/**
 * Account storage operations. The service checks permissions and the SQL implementation rechecks
 * locked rows.
 */
public interface AccountDao {
    Account openAccount(long customerId, AccountType type);

    Optional<Account> account(long id);

    List<Account> accounts(long customerId);

    /** Lock row and enforce ownership, active status and zero balance atomically. */
    Account closeAccount(long id, long customerId);

    /** Lock row; only ACTIVE -> FROZEN or FROZEN -> ACTIVE. */
    Account changeStatus(long id, Status status);
}
