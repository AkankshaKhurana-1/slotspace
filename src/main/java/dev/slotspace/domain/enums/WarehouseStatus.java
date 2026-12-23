package dev.slotspace.domain.enums;

public enum WarehouseStatus {
    DRAFT,
    PENDING_VERIFICATION,
    VERIFIED,
    REJECTED,
    CHANGES_REQUESTED,
    SUSPENDED,
    INACTIVE;

    /** Only verified, non-suspended warehouses are discoverable by customers. */
    public boolean isPubliclyListable() {
        return this == VERIFIED;
    }
}
