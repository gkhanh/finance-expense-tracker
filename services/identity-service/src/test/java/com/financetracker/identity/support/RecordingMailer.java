package com.financetracker.identity.support;

import com.financetracker.identity.mail.Mailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Captures emails instead of sending them, so tests can read the codes inside. */
public class RecordingMailer implements Mailer {

    public record Mail(String to, String subject, String body) {}

    private static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

    private final List<Mail> sent = new CopyOnWriteArrayList<>();

    @Override
    public void send(String to, String subject, String body) {
        sent.add(new Mail(to, subject, body));
    }

    public List<Mail> sentTo(String email) {
        return sent.stream().filter(mail -> mail.to().equalsIgnoreCase(email)).toList();
    }

    /** The 6-digit code in the latest email to this address. */
    public String lastCodeFor(String email) {
        List<Mail> mails = sentTo(email);
        if (mails.isEmpty()) {
            throw new AssertionError("No email was sent to " + email);
        }
        Matcher matcher = CODE.matcher(mails.getLast().body());
        if (!matcher.find()) {
            throw new AssertionError("No code in email: " + mails.getLast().body());
        }
        return matcher.group(1);
    }

    public void clear() {
        sent.clear();
    }
}
