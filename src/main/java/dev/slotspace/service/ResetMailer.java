package dev.slotspace.service;

import dev.slotspace.config.SlotSpaceProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Sends password reset links. In the background, so that the page answers as
 * quickly for an address with no account as for one that has one.
 */
@Component
public class ResetMailer {

    private static final Logger log = LoggerFactory.getLogger(ResetMailer.class);

    private final ObjectProvider<JavaMailSender> mail;
    private final SlotSpaceProperties.Account settings;
    private final ThreadPoolExecutor sending = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(100));

    public ResetMailer(ObjectProvider<JavaMailSender> mail, SlotSpaceProperties properties) {
        this.mail = mail;
        this.settings = properties.getAccount();
    }

    public void send(Long userId, String to, String token, int minutes) {
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(settings.getMailFrom());
        m.setTo(to);
        m.setSubject("Reset your SlotSpace password");
        // The address comes from settings, never from the request: a forged Host
        // header would otherwise send the token to somebody else's site.
        m.setText("Someone asked to reset the password on your SlotSpace account.\n\n"
                + "Choose a new one here. The link works once, for " + minutes + " minutes:\n"
                + settings.getPublicUrl().replaceAll("/+$", "") + "/reset-password?token=" + token + "\n\n"
                + "If this was not you, ignore this message and your password stays as it is.\n");
        try {
            sending.execute(() -> deliver(userId, m));
        } catch (RejectedExecutionException e) {
            log.error("Too many reset emails are waiting; the one for user {} was not sent", userId);
        }
    }

    private void deliver(Long userId, SimpleMailMessage m) {
        try {
            mail.getObject().send(m);
            log.info("Password reset email handed to the mail server for user {}", userId);
        } catch (MailException | org.springframework.beans.BeansException e) {
            log.error("The password reset email for user {} was not sent: {}", userId, e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        sending.shutdown();
    }
}
