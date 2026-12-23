package dev.slotspace.service.payment;

/** The provider could not be reached or said no. Never means "not paid": only "not known". */
public class GatewayException extends RuntimeException {

    private final boolean refused;

    /** @param refused the provider understood and declined, so repeating it unchanged is pointless */
    public GatewayException(String message, boolean refused, Throwable cause) {
        super(message, cause);
        this.refused = refused;
    }

    public boolean isRefused() {
        return refused;
    }
}
