package dev.slotspace.service.review;

import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.WarehouseStatus;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * What an administrator can decide about a listing, and from which status.
 * Anything not in this table is refused, so a listing cannot go live by any
 * route but {@link #APPROVE}.
 */
public enum ReviewDecision {

    APPROVE("Approve", Set.of(WarehouseStatus.PENDING_VERIFICATION),
            WarehouseStatus.VERIFIED, NotificationType.WAREHOUSE_VERIFIED, "is verified and live"),

    REQUEST_CHANGES("Ask for changes", Set.of(WarehouseStatus.PENDING_VERIFICATION),
            WarehouseStatus.CHANGES_REQUESTED, NotificationType.WAREHOUSE_CHANGES_REQUESTED,
            "needs changes before it can be verified"),

    /** Closed: the owner cannot resubmit until an administrator reopens it. */
    REJECT("Reject", Set.of(WarehouseStatus.PENDING_VERIFICATION),
            WarehouseStatus.REJECTED, NotificationType.WAREHOUSE_REJECTED, "was not accepted"),

    SUSPEND("Suspend", Set.of(WarehouseStatus.VERIFIED, WarehouseStatus.INACTIVE),
            WarehouseStatus.SUSPENDED, NotificationType.WAREHOUSE_SUSPENDED,
            "was suspended and is no longer shown to customers"),

    /** Goes back into the queue, never straight to live. */
    REOPEN("Reopen for review", Set.of(WarehouseStatus.SUSPENDED, WarehouseStatus.REJECTED),
            WarehouseStatus.PENDING_VERIFICATION, NotificationType.WAREHOUSE_REOPENED,
            "is being reviewed again");

    private final String label;
    private final Set<WarehouseStatus> from;
    private final WarehouseStatus to;
    private final NotificationType notification;
    private final String outcome;

    ReviewDecision(String label, Set<WarehouseStatus> from, WarehouseStatus to,
                   NotificationType notification, String outcome) {
        this.label = label;
        this.from = from;
        this.to = to;
        this.notification = notification;
        this.outcome = outcome;
    }

    public boolean allowedFrom(WarehouseStatus status) {
        return from.contains(status);
    }

    public static List<ReviewDecision> availableFrom(WarehouseStatus status) {
        return Arrays.stream(values()).filter(d -> d.allowedFrom(status)).toList();
    }

    /** Whether the owner reads the note. An approval's note is for the record only. */
    public boolean noteGoesToOwner() {
        return this != APPROVE;
    }

    public String label() { return label; }
    public WarehouseStatus to() { return to; }
    public NotificationType notification() { return notification; }
    public String outcome() { return outcome; }
}
