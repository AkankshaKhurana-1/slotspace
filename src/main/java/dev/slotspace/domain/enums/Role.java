package dev.slotspace.domain.enums;

/** Platform roles. Spring Security authorities are "ROLE_" + name(). */
public enum Role {
    CUSTOMER, OWNER, ADMIN;

    public String authority() {
        return "ROLE_" + name();
    }
}
