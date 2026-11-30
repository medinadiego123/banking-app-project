package com.revature.bank.dao;

import com.revature.bank.model.Models.*;

import java.util.List;

/** Employee audit storage. Append an event or read an account's filtered activity history. */
public interface ActivityDao {
    void append(ActivityLog log);

    List<ActivityLog> logs(long accountId, LogFilter filter);
}
