package dev.slotspace.service.payment;

import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.report.PayoutDao;
import dev.slotspace.repository.report.PayoutDao.Balance;
import dev.slotspace.repository.report.PayoutDao.Earning;
import dev.slotspace.repository.report.PayoutDao.Payout;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * Owners' earnings, and the transfers an administrator says they have made. This
 * application never sends money to an owner: it works out what is owed and keeps
 * the record. Test payments are shown but nothing can be recorded against them.
 */
@Service
public class PayoutService {

    private static final int ROWS = 200;

    /** @param test the figures are test payments, so nothing is really owed */
    public record Statement(Balance balance, List<Earning> earnings, List<Payout> payouts, boolean test) {}

    private final PayoutDao dao;
    private final UserRepository users;
    private final PaymentMode mode;
    private final AuditService audit;
    private final NotificationService notifications;

    public PayoutService(PayoutDao dao, UserRepository users, PaymentMode mode, AuditService audit,
                         NotificationService notifications) {
        this.dao = dao;
        this.users = users;
        this.mode = mode;
        this.audit = audit;
        this.notifications = notifications;
    }

    public boolean test() {
        return mode.isTest();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<Balance> balances() {
        return dao.balances(test());
    }

    /** For an administrator, or the owner it belongs to. */
    @PreAuthorize("hasRole('ADMIN') or (hasRole('OWNER') and #ownerId == principal.id)")
    @Transactional(readOnly = true)
    public Statement statement(@org.springframework.security.core.parameters.P("ownerId") Long ownerId) {
        Balance b = dao.balance(ownerId, test());
        if (b == null) {
            throw new NotFoundException("Owner", ownerId);
        }
        return new Statement(b, dao.earnings(ownerId, test(), ROWS), dao.payouts(ownerId, ROWS), test());
    }

    /** Writes down a transfer that has already been made. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void record(Long ownerId, BigDecimal amount, LocalDate paidOn, String reference, String note, Long adminId) {
        if (test()) {
            throw new ValidationException("Payments are in test mode, so there is no real money to send.");
        }
        User owner = lockOwner(ownerId);
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new ValidationException("Give the amount in rupees and paise.");
        }
        if (paidOn == null || paidOn.isAfter(LocalDate.now(ZoneId.of("Asia/Kolkata")))) {
            throw new ValidationException("Give the day it was sent. It cannot be in the future.");
        }
        String ref = text(reference, 120, "reference");
        if (ref == null || ref.length() < 4) {
            throw new ValidationException("Give the bank's reference for the transfer, so it can be found again.");
        }
        BigDecimal due = dao.balance(ownerId, false).due();
        if (amount.compareTo(due) > 0) {
            throw new ValidationException("Only ₹" + due.max(BigDecimal.ZERO).toPlainString() + " is due to this owner.");
        }
        if (dao.referenceUsed(ref)) {
            throw new ValidationException("A transfer with this reference is already recorded.");
        }
        dao.add(ownerId, amount, paidOn, ref, text(note, 400, "note"), adminId);
        audit.recordWithin(adminId, "PAYOUT_RECORDED", "User", ownerId,
                Map.of("amount", amount.toPlainString(), "reference", ref));
        notifications.notify(owner, NotificationType.PAYOUT_RECORDED, "A payout was sent to you",
                "₹" + amount.toPlainString() + ", bank reference " + ref + ".", "/owner/earnings");
    }

    /** Takes back an entry made by mistake. It stays on the record. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void cancel(Long payoutId, Long ownerId, String reason, Long adminId) {
        User owner = lockOwner(ownerId);
        String why = text(reason, 400, "reason");
        if (why == null || why.length() < 10) {
            throw new ValidationException("Say what was wrong with it, in at least 10 characters. The owner will read it.");
        }
        BigDecimal amount = dao.voidOne(payoutId, ownerId, why, adminId);
        if (amount == null) {
            throw new ValidationException("This entry was already cancelled.");
        }
        audit.recordWithin(adminId, "PAYOUT_CANCELLED", "User", ownerId,
                Map.of("amount", amount.toPlainString(), "note", why));
        notifications.notify(owner, NotificationType.PAYOUT_CANCELLED, "A payout entry was cancelled",
                "The entry for ₹" + amount.toPlainString() + " was a mistake: " + why, "/owner/earnings");
    }

    /** Two administrators must not both pay out the same balance. */
    private User lockOwner(Long ownerId) {
        return users.lockById(ownerId).filter(u -> u.getRole() == Role.OWNER)
                .orElseThrow(() -> new NotFoundException("Owner", ownerId));
    }

    private static String text(String s, int most, String what) {
        if (s == null || s.isBlank()) {
            return null;
        }
        if (s.strip().length() > most) {
            throw new ValidationException("The " + what + " is too long.");
        }
        return s.strip();
    }
}
