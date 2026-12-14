package com.financetracker.identity.mail;

import com.financetracker.identity.config.IdentityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends email over SMTP (Mailpit locally, a real provider in production) on a background thread.
 *
 * <p>Asynchronous on purpose: the request does not wait for the mail server, and the
 * "forgot password" response takes the same time whether or not the email exists, so timing does
 * not reveal registered addresses. If sending fails, the user simply requests a new code.
 */
@Component
public class SmtpMailer implements Mailer {

    private static final Logger log = LoggerFactory.getLogger(SmtpMailer.class);

    private final JavaMailSender sender;
    private final TaskExecutor executor;
    private final String from;

    public SmtpMailer(JavaMailSender sender, @Qualifier("applicationTaskExecutor") TaskExecutor executor,
                      IdentityProperties properties) {
        this.sender = sender;
        this.executor = executor;
        this.from = properties.mailFrom();
    }

    @Override
    public void send(String to, String subject, String body) {
        executor.execute(() -> {
            try {
                SimpleMailMessage message = new SimpleMailMessage();
                message.setFrom(from);
                message.setTo(to);
                message.setSubject(subject);
                message.setText(body);
                sender.send(message);
            } catch (RuntimeException e) {
                log.warn("Could not send email '{}': {}", subject, e.toString());
            }
        });
    }
}
