package dev.slotspace.service.payment;

import com.fasterxml.jackson.databind.JsonNode;
import dev.slotspace.config.SlotSpaceProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Razorpay's REST API, limited to the handful of calls the platform makes. */
@Component
public class RazorpayGateway implements PaymentGateway {

    /** Ids arrive from the browser and go into URLs. */
    private static final Pattern ID = Pattern.compile("[A-Za-z]+_[A-Za-z0-9]{6,40}");
    private static final String REFUND_NOTE = "slotspace_refund";

    private final SlotSpaceProperties.Payment.Razorpay settings;
    private final RestClient http;

    public RazorpayGateway(SlotSpaceProperties properties) {
        this.settings = properties.getPayment().getRazorpay();
        this.http = RestClient.builder()
                .baseUrl(settings.getApiUrl())
                .requestFactory(ClientHttpRequestFactoryBuilder.detect().build(
                        ClientHttpRequestFactorySettings.defaults()
                                .withConnectTimeout(Duration.ofSeconds(5))
                                .withReadTimeout(Duration.ofSeconds(20))))
                .defaultHeaders(h -> h.setBasicAuth(settings.getKeyId(), settings.getKeySecret()))
                .build();
    }

    @Override
    public String createOrder(long amount, String currency, String reference) {
        return call(HttpMethod.POST, "/v1/orders", Map.of("amount", amount, "currency", currency,
                "receipt", reference, "notes", Map.of("booking", reference))).path("id").asText();
    }

    @Override
    public Charge charge(String chargeId) {
        return charge(call(HttpMethod.GET, "/v1/payments/" + id(chargeId), null));
    }

    @Override
    public List<Charge> chargesFor(String orderId) {
        List<Charge> out = new ArrayList<>();
        call(HttpMethod.GET, "/v1/orders/" + id(orderId) + "/payments", null).path("items")
                .forEach(n -> out.add(charge(n)));
        return out;
    }

    @Override
    public Charge capture(Charge authorized) {
        return charge(call(HttpMethod.POST, "/v1/payments/" + id(authorized.id()) + "/capture",
                Map.of("amount", authorized.amount(), "currency", authorized.currency())));
    }

    @Override
    public Repayment refund(String chargeId, long amount, Long refundId) {
        return repayment(call(HttpMethod.POST, "/v1/payments/" + id(chargeId) + "/refund",
                Map.of("amount", amount, "notes", Map.of(REFUND_NOTE, String.valueOf(refundId)))));
    }

    @Override
    public List<Repayment> repaymentsFor(String chargeId) {
        List<Repayment> out = new ArrayList<>();
        call(HttpMethod.GET, "/v1/payments/" + id(chargeId) + "/refunds", null).path("items")
                .forEach(n -> out.add(repayment(n)));
        return out;
    }

    @Override
    public boolean signedCheckout(String orderId, String chargeId, String signature) {
        return matches((orderId + "|" + chargeId).getBytes(StandardCharsets.UTF_8),
                settings.getKeySecret(), signature);
    }

    @Override
    public boolean signedWebhook(byte[] body, String signature) {
        return matches(body, settings.getWebhookSecret(), signature);
    }

    static Charge charge(JsonNode n) {
        return new Charge(n.path("id").asText(), n.path("order_id").asText(null), n.path("amount").asLong(),
                n.path("currency").asText(), n.path("status").asText());
    }

    static Repayment repayment(JsonNode n) {
        String ours = n.path("notes").path(REFUND_NOTE).asText("");
        return new Repayment(n.path("id").asText(), n.path("payment_id").asText(),
                ours.matches("\\d{1,18}") ? Long.valueOf(ours) : null,
                n.path("amount").asLong(), n.path("status").asText());
    }

    private static boolean matches(byte[] message, String secret, String signature) {
        if (secret == null || secret.isBlank() || signature == null) {
            return false;   // with no secret, anything could be "signed"
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = HexFormat.of().formatHex(mac.doFinal(message)).getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String id(String value) {
        if (value == null || !ID.matcher(value).matches()) {
            throw new GatewayException("Not a provider id", true, null);
        }
        return value;
    }

    private JsonNode call(HttpMethod method, String path, Object body) {
        try {
            RestClient.RequestBodySpec request = http.method(method).uri(path);
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON).body(body);
            }
            JsonNode answer = request.retrieve().body(JsonNode.class);
            if (answer == null) {
                throw new GatewayException("The payment provider sent an empty answer", false, null);
            }
            return answer;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401 || status == 403) {
                // About our key, not about what was asked: the same request can
                // succeed once the key is put right, so it is not a refusal.
                throw new GatewayException("The payment provider did not accept our key (" + status + " to " + method + " "
                        + path + "). SLOTSPACE_RAZORPAY_KEY_ID and SLOTSPACE_RAZORPAY_KEY_SECRET must be a pair that is "
                        + "still active: " + e.getResponseBodyAsString(), false, e);
            }
            // The provider's own words help an administrator; they carry no credentials.
            throw new GatewayException("The payment provider answered " + e.getStatusCode().value()
                    + " to " + method + " " + path + ": " + e.getResponseBodyAsString(),
                    e.getStatusCode().is4xxClientError() && e.getStatusCode().value() != 429, e);
        } catch (RestClientException e) {
            throw new GatewayException("The payment provider could not be reached", false, e);
        }
    }
}
