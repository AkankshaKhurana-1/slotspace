package dev.slotspace.support;

import java.security.SecureRandom;
import java.time.LocalDate;

public final class References {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private References() {
    }

    /** Human-quotable booking reference, e.g. SS-26A3-K7QP. */
    public static String bookingReference() {
        LocalDate today = LocalDate.now();
        StringBuilder tail = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            tail.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        StringBuilder mid = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            mid.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return "SS-%02d%s-%s".formatted(today.getYear() % 100, mid, tail);
    }

    public static String token(int bytes) {
        byte[] buffer = new byte[bytes];
        RANDOM.nextBytes(buffer);
        StringBuilder out = new StringBuilder(bytes * 2);
        for (byte b : buffer) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16));
            out.append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }
}
