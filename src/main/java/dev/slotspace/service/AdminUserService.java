package dev.slotspace.service;

import dev.slotspace.domain.OwnerProfile;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.OwnerProfileRepository;
import dev.slotspace.repository.PasswordResetTokenRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.report.AdminUserDao;
import dev.slotspace.security.Attempts;
import dev.slotspace.security.SignedInSessions;
import dev.slotspace.service.booking.BookingService;
import dev.slotspace.service.review.ListingReviewService;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.TooManyAttemptsException;
import dev.slotspace.support.ValidationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Finding accounts, suspending and reactivating them, and correcting a sign-in address. */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserService {

    public static final int PAGE = 25;
    public static final int MIN_NOTE = 10;
    public static final int MAX_NOTE = 900;

    private static final int STAYS = 12;
    private static final int HISTORY = 12;
    /** Both sides of the booking read this, so it does not say whose account it was, or why. */
    private static final String WITHDRAWN =
            "SlotSpace closed this because an account on it is no longer active. Nothing had been paid.";

    public record Page(List<AdminUserDao.Row> rows, int total, int page) {
        public int pages() {
            return Math.max(1, (total + PAGE - 1) / PAGE);
        }
    }

    public record Stay(String reference, String warehouse, String otherParty, String status, String tone,
                       LocalDate from, LocalDate to, BigDecimal amount) {}

    /** Everything the account page shows. */
    public record Account(Long id, String name, String email, String phone, Role role, UserStatus status,
                          String statusNote, Instant statusChangedAt, Instant joined, Instant lastSignIn,
                          String company, String gstNumber, String address, boolean self, int signedIn,
                          AdminUserDao.Counts counts, List<AdminUserDao.Listing> listings, List<Stay> stays,
                          List<AdminDashboardService.Logged> history, boolean emailOn) {
        public long returning() {
            return listings.stream().filter(AdminUserDao.Listing::withOwner).count();
        }
    }

    /** What a suspension did besides stopping the sign-in. */
    public record Suspended(int listings, int withdrawn, int confirmed) {}

    private final AdminUserDao lookup;
    private final UserRepository users;
    private final OwnerProfileRepository owners;
    private final PasswordResetTokenRepository resetTokens;
    private final BookingRepository bookings;
    private final BookingService booking;
    private final ListingReviewService listings;
    private final AdminDashboardService records;
    private final SignedInSessions sessions;
    private final NotificationService notifications;
    private final AuditService audit;
    private final AccountMailer mailer;
    private final PasswordEncoder encoder;
    private final Attempts attempts;

    public AdminUserService(AdminUserDao lookup, UserRepository users, OwnerProfileRepository owners,
                            PasswordResetTokenRepository resetTokens, BookingRepository bookings,
                            BookingService booking, ListingReviewService listings, AdminDashboardService records,
                            SignedInSessions sessions, NotificationService notifications, AuditService audit,
                            AccountMailer mailer, PasswordEncoder encoder, Attempts attempts) {
        this.attempts = attempts;
        this.lookup = lookup;
        this.users = users;
        this.owners = owners;
        this.resetTokens = resetTokens;
        this.bookings = bookings;
        this.booking = booking;
        this.listings = listings;
        this.records = records;
        this.sessions = sessions;
        this.notifications = notifications;
        this.audit = audit;
        this.mailer = mailer;
        this.encoder = encoder;
    }

    // ---- looking ---------------------------------------------------------

    @Transactional(readOnly = true)
    public Page search(String q, Role role, UserStatus status, int page) {
        AdminUserDao.Found found = lookup.search(q, role, status, page * PAGE, PAGE);
        return new Page(found.rows(), found.total(), page);
    }

    @Transactional(readOnly = true)
    public Account account(Long userId, Long adminId) {
        User u = users.findById(userId).orElseThrow(() -> new NotFoundException("User", userId));
        Optional<OwnerProfile> business = owners.findByUserId(userId);
        return new Account(u.getId(), u.getFullName(), u.getEmail(), u.getPhone(), u.getRole(), u.getStatus(),
                u.getStatusNote(), u.getStatusChangedAt(), u.getCreatedAt(), u.getLastLoginAt(),
                business.map(OwnerProfile::getCompanyName).orElse(null),
                business.map(OwnerProfile::getGstNumber).orElse(null),
                business.map(OwnerProfile::getContactAddress).orElse(null),
                userId.equals(adminId), sessions.elsewhere(userId, null), lookup.counts(userId),
                lookup.listings(userId),
                lookup.stays(userId, STAYS).stream().map(s -> new Stay(s.reference(), s.warehouse(), s.otherParty(),
                        AdminDashboardService.readable(s.status().name()), s.status().tone(), s.from(), s.to(),
                        s.amount())).toList(),
                records.history(userId, HISTORY), notifications.isEmailConfigured());
    }

    // ---- suspending --------------------------------------------------------

    /**
     * Stops the account at once: signed out, listings taken down, and whatever
     * has not been paid for withdrawn. Paid stays are left standing, because
     * somebody's goods or money are in them and a person has to decide.
     */
    @Transactional
    public Suspended suspend(Long userId, String reason, Long adminId) {
        String said = note(reason, "Say why, in at least " + MIN_NOTE + " characters. The person will read it.");
        if (userId.equals(adminId)) {
            throw new ValidationException("You cannot suspend your own account.");
        }
        User user = lock(userId, adminId);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ValidationException("This account is already " + user.getStatus().label().toLowerCase(Locale.ROOT) + ".");
        }
        mark(user, UserStatus.SUSPENDED, said);
        int down = listings.takeDownWithOwner(userId, adminId);
        int withdrawn = 0;
        for (Long id : bookings.findUnpaidInvolving(userId)) {
            withdrawn += booking.withdrawUnpaid(id, adminId, WITHDRAWN) ? 1 : 0;
        }
        users.flush();
        int confirmed = lookup.counts(userId).confirmed();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("note", said);
        details.put("listingsTakenDown", down);
        details.put("requestsWithdrawn", withdrawn);
        details.put("confirmedBookingsLeft", confirmed);
        audit.recordWithin(adminId, "ACCOUNT_SUSPENDED", "User", userId, details);
        afterwards(() -> {
            sessions.signOut(userId, null);
            mailer.notice(userId, user.getEmail(), "Your SlotSpace account is suspended",
                    "An administrator suspended your SlotSpace account.\n\nReason: " + said
                    + "\n\nIf you think this is a mistake, write to us: ", "/contact");
        });
        return new Suspended(down, withdrawn, confirmed);
    }

    /** @return how many listings went back into the review queue */
    @Transactional
    public int reactivate(Long userId, String reason, Long adminId) {
        String said = note(reason, "Say what changed, in at least " + MIN_NOTE + " characters. It goes on the record.");
        User user = lock(userId, adminId);
        if (user.getStatus() != UserStatus.SUSPENDED) {
            throw new ValidationException("This account is not suspended.");
        }
        mark(user, UserStatus.ACTIVE, null);
        int back = listings.returnWithOwner(userId, adminId);
        notifications.notify(user, NotificationType.ACCOUNT_REACTIVATED, "Your account is active again",
                back == 0 ? "You can use SlotSpace as before."
                        : (back == 1 ? "Your listing is" : "Your " + back + " listings are")
                        + " being reviewed before customers can see " + (back == 1 ? "it" : "them") + " again.",
                user.getRole() == Role.OWNER ? "/owner" : "/dashboard");
        audit.recordWithin(adminId, "ACCOUNT_REACTIVATED", "User", userId,
                Map.of("note", said, "listingsBackForReview", back));
        afterwards(() -> mailer.notice(userId, user.getEmail(), "Your SlotSpace account is active again",
                "You can sign in to SlotSpace again: ", "/login"));
        return back;
    }

    // ---- the sign-in address ---------------------------------------------

    /**
     * Whoever reads the new inbox can reset the password, so this hands over the
     * account. It takes the administrator's password as well as their session,
     * and the old address is told.
     */
    @Transactional
    public String changeEmail(Long userId, String wanted, String adminPassword, Long adminId) {
        User user = lock(userId, adminId);
        User admin = users.findById(adminId).orElseThrow(() -> new NotFoundException("User", adminId));
        String key = "user " + adminId;
        Attempts.Answer answer = attempts.take(Attempts.Rule.PASSWORD, key);
        if (!answer.allowed()) {
            throw new TooManyAttemptsException("Too many wrong passwords.", answer.minutes());
        }
        if (!encoder.matches(adminPassword, admin.getPasswordHash())) {
            throw new ValidationException("That is not your own password, so nothing was changed.");
        }
        attempts.clear(Attempts.Rule.PASSWORD, key);
        String before = user.getEmail();
        String after = wanted.trim().toLowerCase(Locale.ROOT);
        if (after.equals(before)) {
            throw new ValidationException("The account already uses that address.");
        }
        if (users.existsByEmailIgnoreCase(after)) {
            throw new ValidationException("Another account already uses that address.");
        }
        user.setEmail(after);
        user.setEmailVerified(false);
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new ValidationException("Another account took that address a moment ago.");
        }
        resetTokens.closeAll(userId, Instant.now());   // sent to the old inbox
        notifications.notify(user, NotificationType.ACCOUNT_EMAIL_CHANGED, "Your sign-in address changed",
                "An administrator changed it from " + before + " to " + after + ".", "/profile");
        audit.recordWithin(adminId, "ACCOUNT_EMAIL_CHANGED", "User", userId,
                Map.of("emailBefore", before, "email", after));
        afterwards(() -> {
            sessions.signOut(userId, null);
            mailer.notice(userId, before, "Your SlotSpace sign-in address changed",
                    "An administrator changed the address you sign in to SlotSpace with. This one no longer works.\n\n"
                    + "If you did not ask for that, write to us: ", "/contact");
            mailer.notice(userId, after, "You now sign in to SlotSpace with this address",
                    "An administrator changed the address on your SlotSpace account to this one. "
                    + "Your password is the same. Sign in: ", "/login");
        });
        return after;
    }

    @Transactional
    public int signOutEverywhere(Long userId, Long adminId) {
        if (userId.equals(adminId)) {
            throw new ValidationException("Sign yourself out of other devices from your profile page.");
        }
        users.findById(userId).orElseThrow(() -> new NotFoundException("User", userId));
        int ended = sessions.signOut(userId, null);
        audit.recordWithin(adminId, "ACCOUNT_SIGNED_OUT", "User", userId, Map.of("sessionsEnded", ended));
        return ended;
    }

    // ---- internals ------------------------------------------------------------

    /**
     * Holds the account for the rest of the transaction. For an administrator's
     * account every administrator is held, so that two of them suspending each
     * other at the same moment cannot both succeed and leave nobody.
     */
    private User lock(Long userId, Long adminId) {
        List<User> admins = users.lockAdmins();
        if (admins.stream().noneMatch(a -> a.getId().equals(adminId) && a.isActive())) {
            throw new ValidationException("Your own account can no longer do this.");
        }
        return admins.stream().filter(a -> a.getId().equals(userId)).findFirst()
                .or(() -> users.lockById(userId))
                .orElseThrow(() -> new NotFoundException("User", userId));
    }

    private static void mark(User user, UserStatus status, String note) {
        user.setStatus(status);
        user.setStatusNote(note);
        user.setStatusChangedAt(Instant.now());
    }

    private static String note(String text, String tooShort) {
        String said = text == null ? "" : text.trim();
        if (said.length() < MIN_NOTE) {
            throw new ValidationException(tooShort);
        }
        if (said.length() > MAX_NOTE) {
            throw new ValidationException("Keep the note under " + MAX_NOTE + " characters.");
        }
        return said;
    }

    /** Once it is certain to have happened, and only then. */
    private static void afterwards(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
