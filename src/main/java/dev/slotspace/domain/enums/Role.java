package dev.slotspace.domain.enums;

/** Platform roles. Spring Security authorities are "ROLE_" + name(). */
public enum Role {
    CUSTOMER("Customer"), OWNER("Owner"), ADMIN("Administrator");

    private final String label;

    Role(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public String authority() {
        return "ROLE_" + name();
    }
}
