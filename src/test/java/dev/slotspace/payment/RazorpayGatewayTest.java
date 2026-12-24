package dev.slotspace.payment;

import com.sun.net.httpserver.HttpServer;
import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.service.payment.GatewayException;
import dev.slotspace.service.payment.PaymentGateway;
import dev.slotspace.service.payment.RazorpayGateway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RazorpayGatewayTest {

    private HttpServer server;
    private RazorpayGateway gateway;
    private int status = 200;
    private String answer = "{}";
    private final List<String> seen = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            seen.add(x.getRequestMethod() + " " + x.getRequestURI() + " "
                    + x.getRequestHeaders().getFirst("Authorization") + " "
                    + new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = answer.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(status, out.length);
            x.getResponseBody().write(out);
            x.close();
        });
        server.start();
        SlotSpaceProperties p = new SlotSpaceProperties();
        var r = p.getPayment().getRazorpay();
        r.setKeyId("rzp_test_abc");
        r.setKeySecret("secret");
        r.setWebhookSecret("hook");
        r.setApiUrl("http://127.0.0.1:" + server.getAddress().getPort());
        gateway = new RazorpayGateway(p);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("an order is asked for in paise, with our credentials")
    void createsAnOrder() {
        answer = "{\"id\":\"order_ABC123\"}";
        assertThat(gateway.createOrder(2927998, "INR", "SS-1")).isEqualTo("order_ABC123");
        assertThat(seen.get(0)).startsWith("POST /v1/orders Basic "
                        + Base64.getEncoder().encodeToString("rzp_test_abc:secret".getBytes()))
                .contains("\"amount\":2927998").contains("\"receipt\":\"SS-1\"");
    }

    @Test
    @DisplayName("only the provider's own signature is accepted")
    void signatures() {
        // printf 'order_1|pay_1' | openssl dgst -sha256 -hmac secret
        String good = "52115a0d3400de9e86aade1f1b6eba9e8974604f4e267a9e9a16633a4c8dd2cb";
        assertThat(gateway.signedCheckout("order_1", "pay_1", good)).isTrue();
        assertThat(gateway.signedCheckout("order_1", "pay_2", good)).isFalse();
        assertThat(gateway.signedCheckout("order_1", "pay_1", good.toUpperCase())).isFalse();
        assertThat(gateway.signedCheckout("order_1", "pay_1", "")).isFalse();
        assertThat(gateway.signedCheckout("order_1", "pay_1", null)).isFalse();
        // printf '{"a":1}' | openssl dgst -sha256 -hmac hook
        assertThat(gateway.signedWebhook("{\"a\":1}".getBytes(), "ba3fb4e7556ed80b45cec362309a7991b612db6f3e5b90375ddab22972b24331")).isTrue();
        assertThat(gateway.signedWebhook("{\"a\": 1}".getBytes(), "ba3fb4e7556ed80b45cec362309a7991b612db6f3e5b90375ddab22972b24331")).isFalse();
    }

    @Test
    @DisplayName("without a webhook secret nothing counts as signed")
    void noSecretNoTrust() {
        assertThat(new RazorpayGateway(new SlotSpaceProperties()).signedWebhook(new byte[0], "")).isFalse();
    }

    @Test
    @DisplayName("a refusal and a breakdown are told apart, because only one is worth repeating")
    void failures() {
        status = 400;
        answer = "{\"error\":{\"description\":\"insufficient balance\"}}";
        assertThatThrownBy(() -> gateway.charge("pay_ABC123")).isInstanceOfSatisfying(GatewayException.class,
                e -> assertThat(e.isRefused()).isTrue()).hasMessageContaining("insufficient balance");
        status = 503;
        assertThatThrownBy(() -> gateway.charge("pay_ABC123")).isInstanceOfSatisfying(GatewayException.class,
                e -> assertThat(e.isRefused()).isFalse());
        server.stop(0);
        assertThatThrownBy(() -> gateway.charge("pay_ABC123")).isInstanceOfSatisfying(GatewayException.class,
                e -> assertThat(e.isRefused()).isFalse());
    }

    @ParameterizedTest
    @ValueSource(strings = {"pay_1/../../refunds", "pay_ABC123?x=1", "", "../orders", "pay ABC123"})
    @DisplayName("an id from the browser cannot steer our own request")
    void idsAreChecked(String id) {
        assertThatThrownBy(() -> gateway.charge(id)).isInstanceOf(GatewayException.class);
        assertThat(seen).isEmpty();
    }

    @Test
    @DisplayName("a refund carries our own number, so it can be recognised later")
    void refunds() {
        answer = "{\"id\":\"rfnd_1\",\"payment_id\":\"pay_ABC123\",\"amount\":500,\"status\":\"processed\","
                + "\"notes\":{\"slotspace_refund\":\"42\"}}";
        PaymentGateway.Repayment r = gateway.refund("pay_ABC123", 500, 42L);
        assertThat(seen.get(0)).contains("POST /v1/payments/pay_ABC123/refund").contains("\"slotspace_refund\":\"42\"");
        assertThat(r.refundId()).isEqualTo(42L);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    @DisplayName("a key that is not accepted says so, and does not count as the refund being refused")
    void aWrongKeyIsNotARefusal(int code) {
        status = code;
        answer = "{\"error\":{\"description\":\"Authentication failed\"}}";
        assertThatThrownBy(() -> gateway.refund("pay_ABC1234", 100, 7L))
                .isInstanceOfSatisfying(GatewayException.class, e -> assertThat(e.isRefused()).isFalse())
                .hasMessageContaining("SLOTSPACE_RAZORPAY_KEY_ID").hasMessageContaining("Authentication failed")
                .hasMessageNotContaining("rzp_test_abc").hasMessageNotContaining("secret\"");
    }
}
