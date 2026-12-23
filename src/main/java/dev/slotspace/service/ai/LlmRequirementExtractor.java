package dev.slotspace.service.ai;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.slotspace.config.SlotSpaceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Reads a customer's sentence with a language model.
 *
 * <p>Three rules shape this class, and all three are about not letting the
 * model overstep:
 *
 * <ol>
 *   <li>It is never shown the warehouse catalogue. It reads the customer's
 *       sentence and nothing else, so it cannot name a warehouse, quote a
 *       price or claim a facility. Choosing and ranking happens afterwards in
 *       {@code WarehouseMatcher}, against the database.</li>
 *   <li>It may only answer with codes from the {@link Vocabulary} it is given,
 *       and every code it returns is checked against that vocabulary again
 *       here. Anything else is dropped and recorded, not shown.</li>
 *   <li>A field the customer did not mention comes back null. The prompt says
 *       so explicitly, because a plausible invented area or budget is worse
 *       than an admitted gap.</li>
 * </ol>
 *
 * <p>If the model cannot be reached the caller falls back to the local rules
 * and the result is relabelled, so nobody is shown keyword matching dressed up
 * as AI.
 */
@Component
public class LlmRequirementExtractor implements RequirementExtractor {

    private static final Logger log = LoggerFactory.getLogger(LlmRequirementExtractor.class);

    private static final String SYSTEM = """
            You read one sentence from someone looking for warehouse storage in
            India and return their requirements as JSON.

            You are reading a request. You are NOT recommending anything. You
            have no list of warehouses, you do not know what exists, and you
            must never name a warehouse, a price per square foot, an owner or
            an address. Another system does the matching against a real
            database.

            Rules:
            - Use null for anything the person did not say. Do not guess a
              number, a city or a date. An honest null is required; an invented
              value is a serious error.
            - goodsCodes and facilityCodes must come from the lists below.
              Return [] rather than a code that is not listed.
            - city must be one of the served cities listed below, spelled
              exactly as listed. If they named a city that is not listed,
              return null for city and say so in "notes".
            - areaSqft is square feet. Convert if they used another unit and
              record the conversion in "assumptions".
            - monthlyBudget is Indian rupees per month, as a plain number.
              Convert lakh and crore. If they gave a total for the whole
              period, divide it and record that in "assumptions".
            - Dates are ISO yyyy-MM-dd. If they gave a duration but no start,
              leave startDate null; do not invent one.
            - "assumptions" lists any interpretation you made that they did not
              state outright. "notes" lists anything you could not honour.

            Served cities: {cities}
            Goods categories: {goods}
            Facilities: {facilities}
            Today is {today}.
            """;

    private final ObjectProvider<ChatModel> models;
    private final SlotSpaceProperties properties;

    public LlmRequirementExtractor(ObjectProvider<ChatModel> models, SlotSpaceProperties properties) {
        this.models = models;
        this.properties = properties;
    }

    @Override
    public ExtractionSource source() {
        return ExtractionSource.LANGUAGE_MODEL;
    }

    /**
     * A model bean exists whenever the starter is on the classpath, even with
     * no key, so availability is the configuration switch rather than the bean.
     */
    @Override
    public boolean isAvailable() {
        return properties.getAi().isEnabled() && models.getIfAvailable() != null;
    }

    @Override
    public ExtractedRequirement extract(String text, Vocabulary vocabulary) {
        Reply reply = ChatClient.create(models.getObject()).prompt()
                .system(s -> s.text(SYSTEM)
                        .param("cities", String.join(", ", vocabulary.cities()))
                        .param("goods", vocabulary.goodsList())
                        .param("facilities", vocabulary.facilityList())
                        .param("today", LocalDate.now().toString()))
                .user(text)
                .call()
                .entity(Reply.class);

        if (reply == null) {
            throw new IllegalStateException("The language model returned no usable answer.");
        }
        return toRequirement(text, reply, vocabulary);
    }

    /**
     * Copies the model's answer across, keeping only what the database can
     * actually honour. A dropped code is recorded so the customer sees that
     * something they asked for went nowhere.
     */
    private ExtractedRequirement toRequirement(String text, Reply reply, Vocabulary vocabulary) {
        ExtractedRequirement.Builder b =
                ExtractedRequirement.builder(text, ExtractionSource.LANGUAGE_MODEL);

        String city = vocabulary.matchCity(reply.city());
        if (reply.city() != null && city == null) {
            b.unknown("No warehouse is listed in " + reply.city()
                    + " yet, so the search covers every city.");
        }
        b.city(city);

        b.areaSqft(positive(reply.areaSqft()))
         .monthlyBudget(positive(reply.monthlyBudget()))
         .minHeightFt(positive(reply.minHeightFt()))
         .palletCount(reply.palletCount() != null && reply.palletCount() > 0 ? reply.palletCount() : null)
         .startDate(date(reply.startDate()))
         .endDate(date(reply.endDate()))
         .temperatureControlled(reply.temperatureControlled())
         .humidityControlled(reply.humidityControlled())
         .hazardous(reply.hazardous())
         .needsForklift(reply.needsForklift());

        for (String code : safe(reply.goodsCodes())) {
            String upper = code == null ? null : code.trim().toUpperCase(Locale.ROOT);
            if (vocabulary.hasGoods(upper)) {
                b.goods(upper);
            } else if (upper != null && !upper.isBlank()) {
                log.debug("Discarded goods code the catalogue does not hold: {}", upper);
            }
        }
        for (String code : safe(reply.facilityCodes())) {
            String upper = code == null ? null : code.trim().toUpperCase(Locale.ROOT);
            if (vocabulary.hasFacility(upper)) {
                b.facility(upper);
            } else if (upper != null && !upper.isBlank()) {
                log.debug("Discarded facility code the catalogue does not hold: {}", upper);
            }
        }

        safe(reply.assumptions()).forEach(b::assumption);
        safe(reply.notes()).forEach(b::unknown);

        // The model is asked for nulls, but a missing field still deserves a
        // prompt back to the customer rather than silence.
        if (reply.areaSqft() == null) {
            b.unknown("How much floor area you need, in square feet");
        }
        if (city == null && reply.city() == null) {
            b.unknown("Which city you need space in");
        }
        if (reply.startDate() == null || reply.endDate() == null) {
            b.unknown("When you need the space, and for how long");
        }
        return b.build();
    }

    private static <T> List<T> safe(List<T> v) {
        return v == null ? List.of() : v;
    }

    private static BigDecimal positive(Double v) {
        return (v == null || v <= 0) ? null : BigDecimal.valueOf(v);
    }

    private static LocalDate date(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(v.trim());
        } catch (java.time.format.DateTimeParseException e) {
            log.debug("Discarded unparseable date from the model: {}", v);
            return null;
        }
    }

    /** The shape the model is asked to answer in. */
    record Reply(
            @JsonProperty("city") String city,
            @JsonProperty("areaSqft") Double areaSqft,
            @JsonProperty("startDate") String startDate,
            @JsonProperty("endDate") String endDate,
            @JsonProperty("monthlyBudget") Double monthlyBudget,
            @JsonProperty("goodsCodes") List<String> goodsCodes,
            @JsonProperty("facilityCodes") List<String> facilityCodes,
            @JsonProperty("minHeightFt") Double minHeightFt,
            @JsonProperty("palletCount") Integer palletCount,
            @JsonProperty("temperatureControlled") Boolean temperatureControlled,
            @JsonProperty("humidityControlled") Boolean humidityControlled,
            @JsonProperty("hazardous") Boolean hazardous,
            @JsonProperty("needsForklift") Boolean needsForklift,
            @JsonProperty("assumptions") List<String> assumptions,
            @JsonProperty("notes") List<String> notes
    ) {}
}
