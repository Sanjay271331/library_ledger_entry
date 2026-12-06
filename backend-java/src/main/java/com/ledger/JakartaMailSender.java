package com.ledger;

import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import java.util.Properties;

/**
 * Jakarta Mail (Angus Mail) SMTP implementation configured from {@code SMTP_HOST}, {@code SMTP_PORT},
 * {@code SMTP_USER}, and {@code SMTP_PASS}.
 */
public class JakartaMailSender implements MailSender {
    private final String host;
    private final int port;
    private final String username;
    private final String password;

    public JakartaMailSender() {
        this(
                System.getenv("SMTP_HOST"),
                parsePort(System.getenv("SMTP_PORT")),
                System.getenv("SMTP_USER"),
                System.getenv("SMTP_PASS")
        );
    }

    public JakartaMailSender(String host, int port, String username, String password) {
        this.host = host == null ? "" : host.trim();
        this.port = port;
        this.username = username == null ? "" : username.trim();
        this.password = password == null ? "" : password;
    }

    @Override
    public void send(String to, String subject, String body) throws Exception {
        if (host.isEmpty() || username.isEmpty() || password.isEmpty()) {
            throw new IllegalStateException("SMTP_HOST, SMTP_PORT, SMTP_USER, and SMTP_PASS environment variables must be set");
        }
        if (to == null || to.isBlank()) {
            throw new IllegalArgumentException("Recipient email address must not be blank");
        }

        Properties props = new Properties();
        props.put("mail.smtp.host", host);
        props.put("mail.smtp.port", String.valueOf(port));
        props.put("mail.smtp.auth", "true");
        if (port == 465) {
            props.put("mail.smtp.ssl.enable", "true");
        } else {
            props.put("mail.smtp.starttls.enable", "true");
        }

        Session session = Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(username, password);
            }
        });

        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress(username));
        message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(to.trim()));
        message.setSubject(subject, "UTF-8");
        message.setText(body, "UTF-8");
        Transport.send(message);
    }

    private static int parsePort(String rawPort) {
        if (rawPort == null || rawPort.isBlank()) {
            return 587;
        }
        return Integer.parseInt(rawPort.trim());
    }
}
