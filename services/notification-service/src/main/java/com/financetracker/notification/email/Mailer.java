package com.financetracker.notification.email;

/** Sends one plain-text email; throws if the mail server did not accept it. */
public interface Mailer {

    void send(String to, String subject, String body);
}
