package com.revature.bank.dao;

import com.revature.bank.model.Models.*;

import java.util.*;

/**
 * Customer storage operations. Authentication hashes are separate from the displayed customer
 * profile.
 */
public interface CustomerDao {
    /** Administrative credential rotation; hashes only. */
    void updateCustomerPassword(long id, String hash);

    Customer createCustomer(String username, String hash, String name, String email);

    Optional<Credential> customerCredential(String username);

    // Optional.empty means no matching row. The service chooses the user-facing error.
    Optional<Customer> customer(long id);

    List<Customer> searchCustomers(String query);

    Customer updateCustomer(long id, String name, String email);
    boolean changeCustomerPassword(long id, String currentHash, String newHash);

    boolean issuePasswordReset(String email, String digest, java.time.Instant expiresAt);

    boolean passwordResetValid(String digest, java.time.Instant now);

    Optional<Long> redeemPasswordReset(String digest, java.time.Instant now, String newHash);
}
