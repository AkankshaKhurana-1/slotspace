package dev.slotspace.support;

/** Base for expected business failures that map to a 4xx response. */
public class DomainException extends RuntimeException {
    public DomainException(String message) {
        super(message);
    }
}
