package com.revature.bank.dao;

import com.revature.bank.model.Models.*;

import java.util.Optional;

/** Employee storage operations. Only trusted local administration creates employees. */
public interface EmployeeDao {
    Optional<Employee> employee(long id);

    /** Administrative credential rotation; hashes only. */
    void updateEmployeePassword(long id, String hash);

    Employee createEmployee(String username, String hash, String name);

    Optional<Credential> employeeCredential(String username);
}
