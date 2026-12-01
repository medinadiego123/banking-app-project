package com.revature.bank.dao;

/** Groups the PostgreSQL storage contracts so the service does not need JDBC classes. */
public interface BankingDao extends CustomerDao, EmployeeDao, AccountDao, TransactionDao, TicketDao {}
