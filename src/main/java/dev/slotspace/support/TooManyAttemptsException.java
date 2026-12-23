package dev.slotspace.support;

/** Asked too often. Shown with status 429 and how long to wait. */
public class TooManyAttemptsException extends DomainException {

    private final long minutes;

    public TooManyAttemptsException(String what, long minutes) {
        super(what + " Try again in " + (minutes == 1 ? "a minute." : minutes + " minutes."));
        this.minutes = minutes;
    }

    public long minutes() {
        return minutes;
    }
}
