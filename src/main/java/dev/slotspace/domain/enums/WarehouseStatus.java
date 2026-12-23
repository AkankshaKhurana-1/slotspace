package dev.slotspace.domain.enums;

public enum WarehouseStatus {
    DRAFT,
    PENDING_VERIFICATION,
    VERIFIED,
    REJECTED,
    CHANGES_REQUESTED,
    SUSPENDED,
    INACTIVE;

    public String label() {
        return switch (this) {
            case DRAFT -> "Draft";
            case PENDING_VERIFICATION -> "Awaiting review";
            case VERIFIED -> "Live";
            case REJECTED -> "Rejected";
            case CHANGES_REQUESTED -> "Changes requested";
            case SUSPENDED -> "Suspended";
            case INACTIVE -> "Inactive";
        };
    }

    /** The status pill's colour, matching the {@code tone-*} classes. */
    public String tone() {
        return switch (this) {
            case VERIFIED -> "ok";
            case PENDING_VERIFICATION, CHANGES_REQUESTED -> "pending";
            default -> "off";
        };
    }

    /** Only verified, non-suspended warehouses are discoverable by customers. */
    public boolean isPubliclyListable() {
        return this == VERIFIED;
    }
}
