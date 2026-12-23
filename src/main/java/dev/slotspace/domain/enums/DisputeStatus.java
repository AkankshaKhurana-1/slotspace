package dev.slotspace.domain.enums;

public enum DisputeStatus {
    OPEN("Waiting for SlotSpace", "pending"),
    UNDER_REVIEW("Being looked into", "pending"),
    RESOLVED("Resolved", "ok"),
    REJECTED("Closed without action", "off"),
    WITHDRAWN("Withdrawn", "off");

    private final String label;
    private final String tone;

    DisputeStatus(String label, String tone) {
        this.label = label;
        this.tone = tone;
    }

    public String label() { return label; }
    public String tone() { return tone; }

    public boolean isLive() {
        return this == OPEN || this == UNDER_REVIEW;
    }
}
