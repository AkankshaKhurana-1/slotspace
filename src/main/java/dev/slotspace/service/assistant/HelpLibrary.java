package dev.slotspace.service.assistant;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.service.PlatformSettings;
import dev.slotspace.service.feedback.DisputeService;
import dev.slotspace.service.payment.PaymentMode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The approved answers, from {@code help/articles.yml}. The FAQ page and the
 * assistant share them, with the platform's real settings filled in.
 */
@Component
public class HelpLibrary {

    public record Article(String id, String group, String question, String answer,
                          String link, String linkLabel, List<String> ask) {}

    private final List<Article> articles;
    private final PlatformSettings settings;
    private final PaymentMode payments;

    public HelpLibrary(PlatformSettings settings, PaymentMode payments) {
        this.settings = settings;
        this.payments = payments;
        try (InputStream in = new ClassPathResource("help/articles.yml").getInputStream()) {
            Object raw = new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
            articles = new ObjectMapper().convertValue(raw, new TypeReference<>() {});
        } catch (IOException e) {
            throw new IllegalStateException("help/articles.yml could not be read", e);
        }
    }

    private Map<String, String> values() {
        return Map.of(
                "{freeHours}", String.valueOf(settings.freeCancelHours()),
                "{payHours}", String.valueOf(settings.paymentWindowHours()),
                "{maxDays}", String.valueOf(settings.maxBookingDays()),
                "{commission}", settings.commissionPercent().signum() == 0
                        ? "SlotSpace takes no commission at the moment."
                        : "SlotSpace keeps " + settings.commissionText() + " of what the customer pays as commission.",
                "{disputeDays}", String.valueOf(DisputeService.DAYS_AFTER_STAY),
                "{paymentNotice}", payments.notice());
    }

    private static Article filled(Article a, Map<String, String> values) {
        String answer = a.answer();
        for (Map.Entry<String, String> v : values.entrySet()) {
            answer = answer.replace(v.getKey(), v.getValue());
        }
        return new Article(a.id(), a.group(), a.question(), answer, a.link(), a.linkLabel(),
                a.ask() == null ? List.of() : a.ask());
    }

    public List<Article> all() {
        Map<String, String> values = values();
        return articles.stream().map(a -> filled(a, values)).toList();
    }

    public Optional<Article> find(String id) {
        return articles.stream().filter(a -> a.id().equals(id)).findFirst().map(a -> filled(a, values()));
    }

    /** For the FAQ page: only the articles meant for it, under their headings. */
    public Map<String, List<Article>> byGroup() {
        Map<String, List<Article>> out = new LinkedHashMap<>();
        all().stream().filter(a -> a.group() != null)
                .forEach(a -> out.computeIfAbsent(a.group(), g -> new java.util.ArrayList<>()).add(a));
        return out;
    }
}
