package dev.slotspace.support;

import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Predicate;

public final class Slugs {

    private Slugs() {
    }

    public static String slugify(String input) {
        if (input == null || input.isBlank()) {
            return "item";
        }
        String normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return normalized.isBlank() ? "item" : normalized;
    }

    /** Appends -2, -3 ... until the slug is free. */
    public static String unique(String base, Predicate<String> exists) {
        String slug = slugify(base);
        if (!exists.test(slug)) {
            return slug;
        }
        for (int i = 2; i < 500; i++) {
            String candidate = slug + "-" + i;
            if (!exists.test(candidate)) {
                return candidate;
            }
        }
        return slug + "-" + System.currentTimeMillis();
    }
}
