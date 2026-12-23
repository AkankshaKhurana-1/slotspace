package dev.slotspace.support;

public class NotFoundException extends DomainException {
    public NotFoundException(String what, Object id) {
        super(what + " " + id + " was not found.");
    }

    public NotFoundException(String message) {
        super(message);
    }
}
