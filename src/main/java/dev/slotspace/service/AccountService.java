package dev.slotspace.service;

import dev.slotspace.domain.OwnerProfile;
import dev.slotspace.domain.PasswordResetToken;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.dto.request.RegistrationForm;
import dev.slotspace.repository.OwnerProfileRepository;
import dev.slotspace.repository.PasswordResetTokenRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.support.Hashes;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.References;
import dev.slotspace.support.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Optional;

/** Registration, profile changes and the password reset flow. */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    private static final int RESET_TOKEN_MINUTES = 45;

    private final UserRepository users;
    private final OwnerProfileRepository ownerProfiles;
    private final PasswordResetTokenRepository resetTokens;
    private final PasswordEncoder encoder;
    private final NotificationService notifications;
    private final AuditService audit;

    public AccountService(UserRepository users, OwnerProfileRepository ownerProfiles,
                          PasswordResetTokenRepository resetTokens, PasswordEncoder encoder,
                          NotificationService notifications, AuditService audit) {
        this.users = users;
        this.ownerProfiles = ownerProfiles;
        this.resetTokens = resetTokens;
        this.encoder = encoder;
        this.notifications = notifications;
        this.audit = audit;
    }

    // ------------------------------------------------------------------

    @Transactional
    public User register(RegistrationForm form, String ipAddress) {
        String email = form.getEmail().trim().toLowerCase(Locale.ROOT);

        if (!form.passwordsMatch()) {
            throw new ValidationException("The two passwords do not match.");
        }
        if (form.getRole() == Role.ADMIN) {
            // Administrators are never self-registered.
            throw new ValidationException("Choose whether you are booking or listing space.");
        }
        if (users.existsByEmailIgnoreCase(email)) {
            throw new ValidationException(
                    "An account already uses that email address. Sign in, or reset the password.");
        }

        User user = new User();
        user.setEmail(email);
        user.setFullName(form.getFullName().trim());
        user.setPhone(blankToNull(form.getPhone()));
        user.setRole(form.getRole());
        user.setPasswordHash(encoder.encode(form.getPassword()));
        user.setStatus(UserStatus.ACTIVE);
        User saved = users.save(user);

        if (form.isOwner()) {
            OwnerProfile profile = new OwnerProfile();
            profile.setUser(saved);
            profile.setCompanyName(blankToNull(form.getCompanyName()));
            ownerProfiles.save(profile);
        }

        notifications.notify(saved, NotificationType.ACCOUNT_REGISTERED,
                "Welcome to SlotSpace",
                form.isOwner()
                        ? "Add your first warehouse and submit it for verification."
                        : "Describe what you need to store and we will find zones that fit.",
                form.isOwner() ? "/owner/warehouses/new" : "/ai-matchmaker");

        audit.record(saved.getId(), "ACCOUNT_REGISTERED", "User", saved.getId(), null, ipAddress);
        return saved;
    }

    @Transactional
    public void updateProfile(Long userId, String fullName, String phone, String companyName) {
        User user = users.findById(userId)
                .orElseThrow(() -> new NotFoundException("User", userId));
        if (fullName != null && !fullName.isBlank()) {
            user.setFullName(fullName.trim());
        }
        user.setPhone(blankToNull(phone));
        users.save(user);

        if (user.getRole() == Role.OWNER) {
            OwnerProfile profile = ownerProfiles.findByUserId(userId).orElseGet(() -> {
                OwnerProfile p = new OwnerProfile();
                p.setUser(user);
                return p;
            });
            profile.setCompanyName(blankToNull(companyName));
            ownerProfiles.save(profile);
        }
        audit.record(userId, "PROFILE_UPDATED", "User", userId);
    }

    @Transactional
    public void changePassword(Long userId, String current, String replacement) {
        User user = users.findById(userId)
                .orElseThrow(() -> new NotFoundException("User", userId));
        if (!encoder.matches(current, user.getPasswordHash())) {
            throw new ValidationException("The current password is not right.");
        }
        if (replacement == null || replacement.length() < 10) {
            throw new ValidationException("Use at least 10 characters for the new password.");
        }
        user.setPasswordHash(encoder.encode(replacement));
        users.save(user);
        audit.record(userId, "PASSWORD_CHANGED", "User", userId);
    }

    // ---- password reset ----------------------------------------------

    /**
     * Creates a reset token when the address exists. Returns the raw token so
     * the caller can build the link; only its hash is stored. The caller must
     * give the same answer whether or not an account was found.
     */
    @Transactional
    public Optional<String> beginPasswordReset(String email, String ipAddress) {
        Optional<User> found = users.findByEmailIgnoreCase(email.trim());
        if (found.isEmpty()) {
            log.debug("Password reset asked for an address with no account");
            return Optional.empty();
        }
        User user = found.get();
        String raw = References.token(32);

        PasswordResetToken token = new PasswordResetToken();
        token.setUser(user);
        token.setTokenHash(Hashes.sha256(raw));
        token.setExpiresAt(Instant.now().plus(RESET_TOKEN_MINUTES, ChronoUnit.MINUTES));
        resetTokens.save(token);

        audit.record(user.getId(), "PASSWORD_RESET_REQUESTED", "User", user.getId(), null, ipAddress);
        return Optional.of(raw);
    }

    @Transactional
    public void completePasswordReset(String rawToken, String newPassword) {
        PasswordResetToken token = resetTokens.findByTokenHash(Hashes.sha256(rawToken))
                .orElseThrow(() -> new ValidationException(
                        "That reset link is not valid. Ask for a new one."));
        if (!token.isUsable()) {
            throw new ValidationException(
                    "That reset link has expired or was already used. Ask for a new one.");
        }
        User user = token.getUser();
        user.setPasswordHash(encoder.encode(newPassword));
        users.save(user);

        token.setUsedAt(Instant.now());
        resetTokens.save(token);
        audit.record(user.getId(), "PASSWORD_RESET_COMPLETED", "User", user.getId());
    }

    /** Expired tokens are cleared hourly so the table does not grow without bound. */
    @Scheduled(fixedDelay = 3_600_000L, initialDelay = 600_000L)
    @Transactional
    public void purgeExpiredResetTokens() {
        int removed = resetTokens.deleteExpired(Instant.now().minus(1, ChronoUnit.DAYS));
        if (removed > 0) {
            log.info("Removed {} expired password reset tokens", removed);
        }
    }

    private String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
