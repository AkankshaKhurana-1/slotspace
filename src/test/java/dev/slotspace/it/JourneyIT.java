package dev.slotspace.it;

import dev.slotspace.domain.User;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.service.payment.BookingHousekeeping;
import dev.slotspace.service.payment.PaymentGateway.Charge;
import dev.slotspace.service.payment.PaymentGateway.Repayment;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The three journeys the platform exists for, through the same addresses a browser uses. */
class JourneyIT extends WithDatabase {

    @Autowired BookingHousekeeping housekeeping;

    @Test
    void fromAnOwnerRegisteringToACustomerReviewingTheirStay() throws Exception {
        // An owner and a customer join.
        register("Asha Rao", "asha@example.test", "OWNER");
        register("Ravi Iyer", "ravi@example.test", "CUSTOMER");
        User asha = users.findByEmailIgnoreCase("asha@example.test").orElseThrow();
        User ravi = users.findByEmailIgnoreCase("ravi@example.test").orElseThrow();

        // The owner describes a building, a zone in it, and shows evidence.
        http.perform(post("/owner/warehouses/save").with(as(asha)).param("name", "Canal Road Godown").param("addressLine1", "Plot 7")
                .param("city", "Ludhiana").param("state", "Punjab").param("pincode", "141010").param("latitude", "30.9").param("longitude", "75.85").param("totalAreaSqft", "5000")
                .param("usableAreaSqft", "4000").param("warehouseType", "GENERAL")).andExpect(status().is3xxRedirection());
        Long w = db.queryForObject("SELECT id FROM warehouses", Long.class);
        http.perform(post("/owner/warehouses/{w}/zones", w).with(as(asha)).param("code", "A1").param("name", "Dock side")
                .param("lengthFt", "40").param("widthFt", "30").param("heightFt", "16").param("usableAreaSqft", "1000")
                .param("pricePerSqftMonth", "15").param("minBookingDays", "7")).andExpect(status().is3xxRedirection());
        http.perform(post("/owner/warehouses/{w}/submit", w).with(as(asha))).andExpect(flash().attributeExists("flashError"));
        http.perform(MockMvcRequestBuilders.multipart("/owner/warehouses/{w}/files/photos", w)
                .file(new MockMultipartFile("photos", "front.jpg", "image/jpeg", photo())).with(as(asha)).with(csrf()));
        http.perform(MockMvcRequestBuilders.multipart("/owner/warehouses/{w}/files/documents", w)
                .file(new MockMultipartFile("document", "deed.pdf", "application/pdf", "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n%%EOF".getBytes()))
                .param("type", "OTHER").with(as(asha)).with(csrf()));
        http.perform(post("/owner/warehouses/{w}/submit", w).with(as(asha))).andExpect(flash().attributeExists("flashOk"));
        http.perform(get("/api/public/warehouses")).andExpect(jsonPath("$.total").value(0));

        // An administrator cannot approve before accepting a document, then can.
        approve(w).andExpect(flash().attribute("flashError", containsString("Not approved")));
        Long paper = db.queryForObject("SELECT id FROM warehouse_documents", Long.class);
        http.perform(post("/admin/verification/{w}/documents/{d}", w, paper).with(as(admin)).param("status", "ACCEPTED"));
        approve(w).andExpect(flash().attributeExists("flashOk"));
        http.perform(get("/api/public/warehouses").param("city", "Ludhiana")).andExpect(jsonPath("$.total").value(1));

        // The customer asks for space and the owner accepts.
        Long z = db.queryForObject("SELECT id FROM warehouse_zones", Long.class);
        String at = http.perform(post("/bookings").with(as(ravi)).param("zoneId", z.toString()).param("area", "300")
                        .param("from", TODAY.plusDays(3).toString()).param("to", TODAY.plusDays(32).toString()))
                .andExpect(redirectedUrlPattern("/bookings/*")).andReturn().getResponse().getRedirectedUrl();
        String reference = at.substring("/bookings/".length());
        Long id = db.queryForObject("SELECT id FROM bookings", Long.class);
        assertThat(db.queryForObject("SELECT price_total FROM bookings", String.class)).isEqualTo("4500.00");
        http.perform(post("/bookings/{id}/approve", id).with(as(asha))).andExpect(flash().attributeExists("flashOk"));

        // A forged claim changes nothing; the provider's word does.
        when(gateway.createOrder(anyLong(), anyString(), anyString())).thenReturn("order_1");
        http.perform(post("/payments/{r}/order", reference).with(as(ravi))).andExpect(status().isOk());
        verify(gateway).createOrder(eq(450_000L), eq("INR"), anyString());
        finish(reference, ravi, "forged").andExpect(flash().attributeExists("flashError"));
        assertThat(state(id)).isEqualTo("PAYMENT_PENDING");
        when(gateway.signedCheckout("order_1", "pay_1", "good")).thenReturn(true);
        when(gateway.chargesFor("order_1")).thenReturn(List.of(new Charge("pay_1", "order_1", 450_000L, "INR", "captured")));
        finish(reference, ravi, "good");
        assertThat(state(id)).isEqualTo("CONFIRMED");

        // The stay passes, and only then can it be reviewed.
        review(reference, ravi);
        assertThat(db.queryForObject("SELECT count(*) FROM reviews", Integer.class)).isZero();
        db.update("UPDATE bookings SET start_date = ?, end_date = ?", TODAY.minusDays(31), TODAY.minusDays(1));
        housekeeping.run();
        assertThat(state(id)).isEqualTo("COMPLETED");
        review(reference, ravi);
        http.perform(get("/api/public/warehouses")).andExpect(jsonPath("$.results[0].rating").value(4.0))
                .andExpect(jsonPath("$.results[0].reviews").value(1));
        http.perform(get(at).with(as(ravi))).andExpect(status().isOk()).andExpect(content().string(containsString("Completed")));
    }

    /** Only the first hundred are looked at closely, so the one that fits has to be among them. */
    @Test
    void theOnlyWarehouseThatFitsIsFoundAmongManyThatDoNot() throws Exception {
        zone(owner, "Small", "Surat");
        db.update("INSERT INTO warehouses (owner_id, name, slug, address_line1, city, state, pincode, total_area_sqft, usable_area_sqft, status, rating_average) "
                + "SELECT owner_id, 'Small ' || g, 'small-' || g, 'x', 'Surat', 'Gujarat', '395001', 900, 900, 'VERIFIED', 5 FROM warehouses, generate_series(1, 130) g");
        WarehouseZone big = zone(owner, "Last But Right", "Pune");
        db.update("UPDATE warehouse_zones SET usable_area_sqft = 1100 WHERE id = ?", big.getId());

        http.perform(post("/ai-matchmaker").with(csrf()).param("q", "1000 sq ft in Surat for 2 months"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Last But Right")));
        assertThat(db.queryForObject("SELECT count(*) FROM recommendation_requests", Integer.class)).isZero();   // not signed in
    }

    /** What they asked is kept, and what is recommended from it follows what is still free. */
    @Test
    void theDashboardRecommendsFromTheLastRequest() throws Exception {
        Long zone = zone(owner, "Loom House", "Surat").getId();
        http.perform(get("/dashboard").with(as(customer))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Recently verified")));

        String from = LocalDate.now().plusDays(10).toString(), to = LocalDate.now().plusDays(60).toString();
        for (int i = 0; i < 22; i++) {
            http.perform(post("/ai-matchmaker/refine").with(as(customer)).param("q", "Room for <b>" + i + "</b> looms")
                    .param("areaSqft", "300").param("startDate", from).param("endDate", to)).andExpect(status().isOk());
        }
        http.perform(post("/ai-matchmaker").with(as(owner)).param("q", "1000 sq ft")).andExpect(status().isOk());

        assertThat(db.queryForObject("SELECT count(*) FROM recommendation_requests", Integer.class)).isEqualTo(20);
        assertThat(db.queryForObject("SELECT count(*) FROM recommendation_requests WHERE customer_id <> ? OR extraction_source <> 'CUSTOMER_EDITED'",
                Integer.class, customer.getId())).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM recommendation_results WHERE score > 0 AND zone_id = ?", Integer.class, zone)).isEqualTo(20);
        http.perform(get("/dashboard").with(as(customer))).andExpect(content().string(allOf(containsString("Recommended for you"),
                containsString("Room for &lt;b&gt;21&lt;/b&gt; looms"), containsString("% match"))));

        db.update("UPDATE warehouse_zones SET status = 'INACTIVE'");
        http.perform(get("/dashboard").with(as(customer))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("% match"))));
    }

    /** Whatever an owner leaves out or overdoes, the form comes back with a reason. It never breaks. */
    @ParameterizedTest
    @CsvSource({"name,''", "addressLine1,''", "city,''", "state,''", "pincode,''", "pincode,12", "latitude,91", "totalAreaSqft,''",
            "totalAreaSqft,1e15", "usableAreaSqft,6000", "totalAreaSqft,lots", "warehouseType,CASTLE"})
    void aListingWithAFieldWrongComesBack(String field, String value) throws Exception {
        var form = post("/owner/warehouses/save").with(as(owner));
        Map<String, String> good = new HashMap<>(Map.of("name", "Godown", "addressLine1", "Plot 7", "city", "Ludhiana", "state", "Punjab",
                "pincode", "141010", "latitude", "30.9", "longitude", "75.85", "totalAreaSqft", "5000", "usableAreaSqft", "4000",
                "warehouseType", "GENERAL"));
        good.put(field, value);
        good.forEach(form::param);
        http.perform(form).andExpect(status().isOk()).andExpect(content().string(allOf(containsString("class=\"err\""), not(containsString("Failed to convert")))));
        assertThat(db.queryForObject("SELECT count(*) FROM warehouses", Integer.class)).isZero();
    }

    @Test
    void anEarlyCancellationCannotBeRefundedShortOrTwice() throws Exception {
        Long id = paid(10, 12);
        when(gateway.refund(eq("pay_9"), anyLong(), any())).thenAnswer(a ->
                new Repayment("rfnd_1", "pay_9", a.getArgument(2), a.getArgument(1), "processed"));
        http.perform(post("/bookings/{id}/cancel", id).with(as(customer)).param("reason", "Plans changed"));
        decide(id, "150").andExpect(flash().attributeExists("flashError"));   // the terms promise all of it
        verify(gateway, never()).refund(anyString(), anyLong(), any());
        decide(id, "200").andExpect(flash().attributeExists("flashOk"));
        decide(id, "200");
        housekeeping.run();
        verify(gateway, times(1)).refund(eq("pay_9"), eq(20_000L), any());
        assertThat(state(id)).isEqualTo("REFUNDED");
    }

    @Test
    void cancellingLateWaitsForAnAdministrator() throws Exception {
        Long id = paid(1, 3);
        http.perform(post("/bookings/{id}/cancel", id).with(as(customer)).param("reason", "Plans changed"));
        housekeeping.run();
        verify(gateway, never()).refund(anyString(), anyLong(), any());
        assertThat(state(id)).isEqualTo("REFUND_PENDING");
    }

    @Test
    void aPaymentOfTheWrongAmountConfirmsNothing() throws Exception {
        WarehouseZone z = zone(owner, "Short", "Pune");
        Long id = ask(customer, z, 5, 7);
        bookings.approve(id, owner.getId(), null);
        String reference = db.queryForObject("SELECT reference FROM bookings", String.class);
        when(gateway.createOrder(anyLong(), anyString(), anyString())).thenReturn("order_2");
        when(gateway.signedCheckout(anyString(), anyString(), anyString())).thenReturn(true);
        when(gateway.chargesFor("order_2")).thenReturn(List.of(new Charge("pay_2", "order_2", 100L, "INR", "captured")));
        http.perform(post("/payments/{r}/order", reference).with(as(customer)));
        finish(reference, customer, "good");
        assertThat(state(id)).isNotEqualTo("CONFIRMED");
    }

    private org.springframework.test.web.servlet.ResultActions decide(Long id, String amount) throws Exception {
        return http.perform(post("/admin/refunds/{id}", id).with(as(admin)).param("amount", amount)
                .param("note", "Cancelled ten days ahead, so all of it goes back."));
    }

    private Long paid(int from, int to) {
        WarehouseZone z = zone(owner, "Paid for", "Pune");
        Long id = ask(customer, z, from, to);
        bookings.approve(id, owner.getId(), null);
        db.update("INSERT INTO payments (booking_id, provider_order_id, provider_payment_id, amount, status, test_mode, paid_at) "
                + "SELECT id, 'order_9', 'pay_9', price_total, 'PAID', true, now() FROM bookings WHERE id = ?", id);
        db.update("UPDATE bookings SET status = 'CONFIRMED', price_total = 200 WHERE id = ?", id);
        db.update("UPDATE payments SET amount = 200");
        return id;
    }

    private void register(String name, String email, String role) throws Exception {
        http.perform(post("/register").param("fullName", name).param("email", email).param("password", "Godown#2027")
                        .param("confirmPassword", "Godown#2027").param("role", role).param("acceptTerms", "true"))
                .andExpect(redirectedUrl("/login?registered=1"));
    }

    private org.springframework.test.web.servlet.ResultActions approve(Long w) throws Exception {
        String page = http.perform(get("/admin/verification/{w}", w).with(as(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Matcher m = Pattern.compile("name=\"fingerprint\" value=\"([^\"]+)\"").matcher(page);
        assertThat(m.find()).isTrue();
        return http.perform(post("/admin/verification/{w}/decision", w).with(as(admin)).param("decision", "APPROVE")
                .param("note", "Deed and photographs agree with the address.").param("fingerprint", m.group(1)));
    }

    private org.springframework.test.web.servlet.ResultActions finish(String reference, User who, String signature) throws Exception {
        return http.perform(post("/payments/{r}/finish", reference).with(as(who)).param("razorpay_order_id", orderOf(reference))
                .param("razorpay_payment_id", "pay_1").param("razorpay_signature", signature));
    }

    private String orderOf(String reference) {
        return db.queryForObject("SELECT provider_order_id FROM payments p JOIN bookings b ON b.id = p.booking_id "
                + "WHERE b.reference = ?", String.class, reference);
    }

    private void review(String reference, User who) throws Exception {
        http.perform(post("/bookings/{r}/review", reference).with(as(who)).param("rating", "4").param("title", "Dry and tidy")
                .param("body", "The zone was as described and the dock was free."));
    }

    private static byte[] photo() throws Exception {
        BufferedImage i = new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 1200; x++) {
            for (int y = 0; y < 800; y++) {
                i.setRGB(x, y, (x * 31 + y * 17) & 0xffffff);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(i, "jpg", out);
        return out.toByteArray();
    }
}
