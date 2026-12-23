package dev.slotspace.domain.enums;

/** Only an ACTIVE account can sign in. */
public enum UserStatus {
    ACTIVE("Active", "ok"),
    SUSPENDED("Suspended", "off"),
    PENDING("Not yet active", "pending"),
    DEACTIVATED("Closed", "off");

    private final String label;
    private final String tone;

    UserStatus(String label, String tone) {
        this.label = label;
        this.tone = tone;
    }

    public String label() {
        return label;
    }

    public String tone() {
        return tone;
    }
}
