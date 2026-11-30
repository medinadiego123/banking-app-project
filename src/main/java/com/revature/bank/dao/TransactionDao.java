package com.revature.bank.dao;

import com.revature.bank.model.Models.*;

import java.math.BigDecimal;
import java.util.*;

/** Storage contract for money movement and its history, without exposing SQL classes. */
public interface TransactionDao {
    /**
     * Atomic balance and ledger updates. Revalidate owner/status/funds under ordered row locks.
     * customerId is required for customer operations; employeeId is required for wires only.
     */
    List<Transaction> move(
            long source,
            Long destination,
            BigDecimal amount,
            TransactionType type,
            Long customerId,
            Long employeeId);

    List<Transaction> history(long accountId, TransactionFilter filter);

    Optional<Transaction> transaction(UUID id);
}
