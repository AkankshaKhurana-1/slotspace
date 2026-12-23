package dev.slotspace.support;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

public final class Money {

    private static final Locale INDIA = Locale.of("en", "IN");

    private Money() {
    }

    public static BigDecimal scale(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    public static String format(BigDecimal value) {
        NumberFormat format = NumberFormat.getCurrencyInstance(INDIA);
        format.setMaximumFractionDigits(0);
        return format.format(value == null ? BigDecimal.ZERO : value);
    }

    /** Razorpay and most Indian gateways take the amount in paise. */
    public static long toMinorUnits(BigDecimal amount) {
        return scale(amount).multiply(BigDecimal.valueOf(100)).longValueExact();
    }
}
