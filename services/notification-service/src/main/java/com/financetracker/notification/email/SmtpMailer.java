package com.financetracker.notification.email;

import com.financetracker.notification.config.NotificationProperties;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** SMTP through Spring's JavaMailSender (Mailpit locally, a real server in production). */
@Component
class SmtpMailer implements Mailer {

    private final JavaMailSender mail;
    private final String from;

    SmtpMailer(JavaMailSender mail, NotificationProperties properties) {
        this.mail = mail;
        this.from = properties.mailFrom();
    }

    @Override
    public void send(String to, String subject, String body) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        mail.send(message);
    }
}
