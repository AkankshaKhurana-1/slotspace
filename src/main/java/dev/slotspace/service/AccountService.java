package dev.slotspace.service;

import dev.slotspace.domain.OwnerProfile;
import dev.slotspace.domain.PasswordResetToken;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.dto.request.ProfileForm;
import dev.slotspace.dto.request.RegistrationForm;
import dev.slotspace.repository.OwnerProfileRepository;
import dev.slotspace.repository.PasswordResetTokenRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.security.Attempts;
import dev.slotspace.security.SignedInSessions;
import dev.slotspace.support.Hashes;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.References;
import dev.slotspace.support.TooManyAttemptsException;
import dev.slotspace.support.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/** Registration, profile changes and the password reset flow. */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    private static final int RESET_TOKEN_MINUTES = 45;
    private static final int RESET_PAUSE_SECONDS = 60;

    private final UserRepository users;
    private final OwnerProfileRepository ownerProfiles;
    private final PasswordResetTokenRepository resetTokens;
    private final PasswordEncoder encoder;
    private final NotificationService notifications;
    private final AuditService audit;
    private final WarehouseRepository warehouses;
    private final SignedInSessions sessions;
    private final AccountMailer mailer;
    private final Attempts attempts;

    public AccountService(UserRepository users, OwnerProfileRepository ownerProfiles,
                          PasswordResetTokenRepository resetTokens, PasswordEncoder encoder,
                          NotificationService notifications, AuditService audit,
                          WarehouseRepository warehouses, SignedInSessions sessions, AccountMailer mailer,
                          Attempts attempts) {
        this.attempts = attempts;
        this.users = users;
        this.ownerProfiles = ownerProfiles;
        this.resetTokens = resetTokens;
        this.encoder = encoder;
        this.notifications = notifications;
        this.audit = audit;
        this.warehouses = warehouses;
        this.sessions = sessions;
        this.mailer = mailer;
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
        User saved;
        try {
            saved = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new ValidationException("An account already uses that email address. Sign in, or reset the password.");
        }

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

    /** What the profile page shows. */
    public record Profile(Long id, String email, String fullName, String phone, Role role, Instant joined, Instant lastSignIn,
                          String companyName, String gstNumber, String contactAddress) {}

    @Transactional(readOnly = true)
    public Profile profile(Long userId) {
        User u = find(userId);
        Optional<OwnerProfile> owner = ownerProfiles.findByUserId(userId);
        return new Profile(u.getId(), u.getEmail(), u.getFullName(), u.getPhone(), u.getRole(), u.getCreatedAt(),
                u.getLastLoginAt(), owner.map(OwnerProfile::getCompanyName).orElse(null),
                owner.map(OwnerProfile::getGstNumber).orElse(null),
                owner.map(OwnerProfile::getContactAddress).orElse(null));
    }

    /** @return the account as it now stands */
    @Transactional
    public User updateProfile(Long userId, ProfileForm form) {
        User user = find(userId);
        Set<String> changed = new LinkedHashSet<>();
        set("name", user.getFullName(), form.getFullName().trim(), user::setFullName, changed);
        set("phone", user.getPhone(), blankToNull(form.getPhone()), user::setPhone, changed);

        if (user.getRole() == Role.OWNER) {
            OwnerProfile p = ownerProfiles.findByUserId(userId).orElseGet(() -> {
                OwnerProfile fresh = new OwnerProfile();
                fresh.setUser(user);
                return ownerProfiles.save(fresh);
            });
            String company = p.getCompanyName();
            String gst = p.getGstNumber();
            set("company", company, blankToNull(form.getCompanyName()), p::setCompanyName, changed);
            set("GST number", gst, blankToNull(form.getGstNumber()), p::setGstNumber, changed);
            set("contact address", p.getContactAddress(), blankToNull(form.getContactAddress()),
                    p::setContactAddress, changed);

            // Customers read the business name beside "an administrator reviewed this
            // owner's documents", so a change after that review has to be looked at.
            boolean business = changed.contains("company") || changed.contains("GST number");
            if (business) {
                p.setVerified(false);
            }
            if (business && warehouses.existsByOwnerIdAndStatus(userId, WarehouseStatus.VERIFIED)) {
                notifications.notifyAdmins(NotificationType.OWNER_DETAILS_CHANGED,
                        "An owner with live listings changed their business details",
                        user.getEmail() + ". Company: " + said(company) + " to " + said(p.getCompanyName())
                                + ". GST number: " + said(gst) + " to " + said(p.getGstNumber()) + ".",
                        "/admin/users/" + userId);
                audit.recordWithin(userId, "PROFILE_UPDATED", "User", userId, Map.of(
                        "changed", String.join(", ", changed),
                        "companyBefore", said(company), "company", said(p.getCompanyName()),
                        "gstBefore", said(gst), "gst", said(p.getGstNumber())));
                return user;
            }
        }
        if (!changed.isEmpty()) {
            audit.recordWithin(userId, "PROFILE_UPDATED", "User", userId,
                    Map.of("changed", String.join(", ", changed)));
        }
        return user;
    }

    private static void set(String what, String before, String after, Consumer<String> setter, Set<String> changed) {
        if (!Objects.equals(before, after)) {
            setter.accept(after);
            changed.add(what);
        }
    }

    private static String said(String value) {
        return value == null ? "none" : value;
    }

    /**
     * Signs the account out everywhere but here: whoever else knew the old
     * password must not stay signed in.
     *
     * @return how many other sessions were ended
     */
    @Transactional
    public int changePassword(Long userId, String current, String replacement, String thisSession) {
        User user = find(userId);
        String key = "user " + userId;
        Attempts.Answer answer = attempts.take(Attempts.Rule.PASSWORD, key);
        if (!answer.allowed()) {
            throw new TooManyAttemptsException("Too many wrong passwords.", answer.minutes());
        }
        if (!encoder.matches(current, user.getPasswordHash())) {
            throw new ValidationException("That is not your current password.");
        }
        attempts.clear(Attempts.Rule.PASSWORD, key);
        if (current.equals(replacement)) {
            throw new ValidationException("Choose a password that is different from your current one.");
        }
        user.setPasswordHash(encoder.encode(replacement));
        resetTokens.closeAll(userId, Instant.now());
        int ended = sessions.signOut(userId, thisSession);
        audit.recordWithin(userId, "PASSWORD_CHANGED", "User", userId, Map.of("otherSessionsEnded", ended));
        return ended;
    }

    private User find(Long userId) {
        return users.findById(userId).orElseThrow(() -> new NotFoundException("User", userId));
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
        if (resetTokens.existsByUserIdAndUsedAtIsNullAndCreatedAtAfter(user.getId(),
                Instant.now().minus(RESET_PAUSE_SECONDS, ChronoUnit.SECONDS))) {
            return Optional.empty();   // one is already on its way; do not fill somebody's inbox
        }
        String raw = References.token(32);

        PasswordResetToken token = new PasswordResetToken();
        token.setUser(user);
        token.setTokenHash(Hashes.sha256(raw));
        token.setExpiresAt(Instant.now().plus(RESET_TOKEN_MINUTES, ChronoUnit.MINUTES));
        resetTokens.save(token);

        audit.record(user.getId(), "PASSWORD_RESET_REQUESTED", "User", user.getId(), null, ipAddress);
        if (notifications.isEmailConfigured()) {
            mailer.send(user.getId(), user.getEmail(), raw, RESET_TOKEN_MINUTES);
        }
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

        resetTokens.closeAll(user.getId(), Instant.now());
        sessions.signOut(user.getId(), null);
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
