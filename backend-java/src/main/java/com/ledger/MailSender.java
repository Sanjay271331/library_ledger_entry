package com.ledger;

/**
 * Abstraction for sending reminder emails.
 */
public interface MailSender {
    void send(String to, String subject, String body) throws Exception;
}
