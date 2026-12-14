package com.financetracker.notification.support;

import com.financetracker.notification.email.Mailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Replaces SMTP in tests: records what would be sent, or fails like a broken mail server. */
public class RecordingMailer implements Mailer {

    public record Sent(String to, String subject, String body) {}

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private volatile boolean failing;

    @Override
    public void send(String to, String subject, String body) {
        if (failing) {
            throw new IllegalStateException("SMTP server unavailable");
        }
        sent.add(new Sent(to, subject, body));
    }

    public List<Sent> sentTo(String address) {
        return sent.stream().filter(s -> s.to().equals(address)).toList();
    }

    public void failing(boolean failing) {
        this.failing = failing;
    }
}
