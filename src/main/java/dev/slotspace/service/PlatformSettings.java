package dev.slotspace.service;

import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.support.ValidationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The rules an administrator can change while the platform runs. Read from the
 * database each time, so every server agrees at once. Each one applies to what
 * is agreed from now on: a booking keeps the terms it was made under.
 */
@Service
public class PlatformSettings {

    public enum Name {
        FREE_CANCEL_HOURS("Free cancellation", "hours before the first day",
                "A customer who cancels a paid booking earlier than this gets all of it back. Applies to requests made from now on.",
                0, 720, 0),
        PAYMENT_WINDOW_HOURS("Time to pay", "hours after the owner accepts",
                "An accepted booking that is not paid for in this time is released. Applies to requests accepted from now on.",
                1, 168, 0),
        MAX_BOOKING_DAYS("Longest booking", "days",
                "The most days one booking can cover.", 1, 1825, 0),
        COMMISSION_PERCENT("Commission", "% of what the customer pays",
                "Taken from the owner's share. 0 means none. Applies to requests accepted from now on.", 0, 50, 2);

        private final String label;
        private final String unit;
        private final String help;
        private final BigDecimal least;
        private final BigDecimal most;
        private final int decimals;

        Name(String label, String unit, String help, int least, int most, int decimals) {
            this.label = label;
            this.unit = unit;
            this.help = help;
            this.least = BigDecimal.valueOf(least);
            this.most = BigDecimal.valueOf(most);
            this.decimals = decimals;
        }

        public String label() { return label; }
        public String unit() { return unit; }
        public String help() { return help; }
        public BigDecimal least() { return least; }
        public BigDecimal most() { return most; }
        public String step() { return decimals == 0 ? "1" : "0.01"; }
    }

    /** @param standard what applies when nobody has changed it */
    public record Setting(Name name, String value, String standard) {
        public boolean changed() {
            return !value.equals(standard);
        }
    }

    private final Function<String, String> stored;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Map<Name, BigDecimal> standard = new EnumMap<>(Name.class);

    @org.springframework.beans.factory.annotation.Autowired
    public PlatformSettings(JdbcTemplate jdbc, SlotSpaceProperties properties, AuditService audit) {
        this(name -> jdbc.query("SELECT value FROM platform_settings WHERE name = ?",
                rs -> rs.next() ? rs.getString(1) : null, name), jdbc, properties, audit);
    }

    private PlatformSettings(Function<String, String> stored, JdbcTemplate jdbc, SlotSpaceProperties properties,
                             AuditService audit) {
        this.stored = stored;
        this.jdbc = jdbc;
        this.audit = audit;
        SlotSpaceProperties.Booking b = properties.getBooking();
        standard.put(Name.FREE_CANCEL_HOURS, BigDecimal.valueOf(b.getCancellationFreeHours()));
        standard.put(Name.PAYMENT_WINDOW_HOURS, BigDecimal.valueOf(b.getPaymentWindowHours()));
        standard.put(Name.MAX_BOOKING_DAYS, BigDecimal.valueOf(b.getMaxBookingDays()));
        standard.put(Name.COMMISSION_PERCENT, BigDecimal.ZERO);
    }

    /** Only what the configuration says, for tests that have no database. */
    public static PlatformSettings of(SlotSpaceProperties properties) {
        return new PlatformSettings(name -> null, null, properties, null);
    }

    public int freeCancelHours() {
        return value(Name.FREE_CANCEL_HOURS).intValueExact();
    }

    public int paymentWindowHours() {
        return value(Name.PAYMENT_WINDOW_HOURS).intValueExact();
    }

    public int maxBookingDays() {
        return value(Name.MAX_BOOKING_DAYS).intValueExact();
    }

    /** Zero when there is none. */
    public BigDecimal commissionPercent() {
        return value(Name.COMMISSION_PERCENT);
    }

    /** "none", or for example "7.5%". */
    public String commissionText() {
        BigDecimal c = commissionPercent();
        return c.signum() == 0 ? "none" : plain(c) + "%";
    }

    public List<Setting> all() {
        return java.util.Arrays.stream(Name.values())
                .map(n -> new Setting(n, plain(value(n)), plain(standard.get(n)))).toList();
    }

    /**
     * Saves the whole form or none of it.
     *
     * @return what changed, in words
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public List<String> save(Map<Name, String> wanted, Long adminId) {
        Map<Name, BigDecimal> next = new LinkedHashMap<>();
        for (Name n : Name.values()) {
            next.put(n, parse(n, wanted.get(n)));
        }
        List<String> changes = new ArrayList<>();
        Map<String, Object> details = new LinkedHashMap<>();
        next.forEach((n, v) -> {
            BigDecimal before = value(n);
            if (before.compareTo(v) == 0) {
                return;
            }
            jdbc.update("""
                    INSERT INTO platform_settings (name, value, updated_by) VALUES (?, ?, ?)
                    ON CONFLICT (name) DO UPDATE SET value = excluded.value, updated_by = excluded.updated_by, updated_at = now()
                    """, n.name(), plain(v), adminId);
            changes.add(n.label() + ": " + plain(before) + " to " + plain(v));
            details.put(n.label(), plain(before) + " to " + plain(v));
        });
        if (!changes.isEmpty()) {
            audit.recordWithin(adminId, "SETTINGS_CHANGED", null, null, details);
        }
        return changes;
    }

    private static BigDecimal parse(Name n, String raw) {
        BigDecimal v;
        try {
            v = new BigDecimal(raw == null ? "" : raw.strip());
        } catch (NumberFormatException e) {
            throw new ValidationException(n.label() + " needs a number.");
        }
        // Rejected by size first: 1E+999999999 is a number too.
        if (v.compareTo(n.least) < 0 || v.compareTo(n.most) > 0) {
            throw new ValidationException(n.label() + " must be between " + plain(n.least) + " and " + plain(n.most) + ".");
        }
        try {
            return v.setScale(n.decimals, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new ValidationException(n.label() + (n.decimals == 0 ? " must be a whole number." : " can have two decimal places."));
        }
    }

    private BigDecimal value(Name n) {
        String v = stored.apply(n.name());
        return v == null ? standard.get(n) : new BigDecimal(v);
    }

    private static String plain(BigDecimal v) {
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }
}
