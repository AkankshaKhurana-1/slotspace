package dev.slotspace.service.payment;

import java.util.List;

/** What the platform needs from a payment provider. Amounts are in paise. */
public interface PaymentGateway {

    /** @param status created, authorized, captured, refunded or failed */
    record Charge(String id, String orderId, long amount, String currency, String status) {
        boolean captured() { return "captured".equals(status); }
        boolean authorized() { return "authorized".equals(status); }
    }

    /** @param refundId our own refund's id, carried in the provider's notes; null when it was not ours */
    record Repayment(String id, String chargeId, Long refundId, long amount, String status) {}

    /** Creates something the customer can pay against, and returns its id. */
    String createOrder(long amount, String currency, String reference);

    Charge charge(String chargeId);

    List<Charge> chargesFor(String orderId);

    Charge capture(Charge authorized);

    Repayment refund(String chargeId, long amount, Long refundId);

    List<Repayment> repaymentsFor(String chargeId);

    /** Whether the provider itself signed this pairing of order and payment. */
    boolean signedCheckout(String orderId, String chargeId, String signature);

    boolean signedWebhook(byte[] body, String signature);
}
