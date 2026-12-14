package com.financetracker.identity.mail;

/**
 * Sends plain-text emails. An interface so tests can capture messages (and read the codes in them)
 * without an SMTP server.
 */
public interface Mailer {

    void send(String to, String subject, String body);
}
