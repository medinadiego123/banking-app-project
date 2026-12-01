package com.revature.bank.dao;

import com.revature.bank.model.Models.*;
import java.util.List;

public interface TicketDao {
    HelpTicket createTicket(long customerId, String subject, String message);

    List<HelpTicket> tickets(Long customerId);

    TicketThread ticket(long ticketId, Long customerId);

    TicketReply replyToTicket(long ticketId, long employeeId, String message);

    HelpTicket setTicketStatus(long ticketId, TicketStatus status);
}
