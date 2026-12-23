package dev.slotspace.service;

import dev.slotspace.config.SlotSpaceProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Email about an account: password reset links and what an administrator changed.
 * In the background, so that the reset page answers as quickly for an address
 * with no account as for one that has one.
 */
@Component
public class AccountMailer {

    private static final Logger log = LoggerFactory.getLogger(AccountMailer.class);

    private final ObjectProvider<JavaMailSender> mail;
    private final SlotSpaceProperties.Account settings;
    private final ThreadPoolExecutor sending = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(100));

    private final String mailHost;

    public AccountMailer(ObjectProvider<JavaMailSender> mail, SlotSpaceProperties properties,
                         @Value("${spring.mail.host:}") String mailHost) {
        this.mailHost = mailHost;
        this.mail = mail;
        this.settings = properties.getAccount();
    }

    public void send(Long userId, String to, String token, int minutes) {
        post(userId, to, "Reset your SlotSpace password", "password reset email",
                "Someone asked to reset the password on your SlotSpace account.\n\n"
                + "Choose a new one here. The link works once, for " + minutes + " minutes:\n"
                + link("/reset-password?token=" + token) + "\n\n"
                + "If this was not you, ignore this message and your password stays as it is.\n");
    }

    /** Does nothing without a mail server; the pages say so where it matters. */
    public void notice(Long userId, String to, String subject, String text, String path) {
        if (!mailHost.isBlank()) {
            post(userId, to, subject, "account notice", text + link(path) + "\n");
        }
    }

    /**
     * The address comes from settings, never from the request: a forged Host
     * header would otherwise send a token to somebody else's site.
     */
    private String link(String path) {
        return settings.getPublicUrl().replaceAll("/+$", "") + path;
    }

    private void post(Long userId, String to, String subject, String kind, String text) {
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(settings.getMailFrom());
        m.setTo(to);
        m.setSubject(subject);
        m.setText(text);
        try {
            sending.execute(() -> deliver(userId, kind, m));
        } catch (RejectedExecutionException e) {
            log.error("Too many emails are waiting; the {} for user {} was not sent", kind, userId);
        }
    }

    private void deliver(Long userId, String kind, SimpleMailMessage m) {
        try {
            mail.getObject().send(m);
            log.info("The {} for user {} was handed to the mail server", kind, userId);
        } catch (MailException | org.springframework.beans.BeansException e) {
            log.error("The {} for user {} was not sent: {}", kind, userId, e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        sending.shutdown();
    }
}
