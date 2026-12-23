package dev.slotspace.service.ai;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a sentence with keyword and number rules, with no language model.
 *
 * <p>This is what runs when no AI provider is configured. It is deliberately
 * capable enough to develop and demonstrate the platform against — it handles
 * areas, budgets, cities, dates, durations, heights, pallets and the common
 * ways people describe their goods — but it is pattern matching, and a result
 * it produces is labelled {@link ExtractionSource#RULE_BASED} so that it is
 * never shown to anyone as the work of a language model.
 *
 * <p>Where it has to decide something the customer did not say, it records the
 * decision in {@code assumptions} rather than burying it.
 */
@Component
public class RuleBasedRequirementExtractor implements RequirementExtractor {

    // 2,000 sq ft · 2000 sqft · 2000 square feet · 2000 sf
    private static final Pattern AREA = Pattern.compile(
            "(\\d[\\d,]*(?:\\.\\d+)?)\\s*(?:sq\\.?\\s*ft|sqft|sq\\.?\\s*feet|square\\s*feet|sf)\\b",
            Pattern.CASE_INSENSITIVE);

    // 50,000 rupees · rs 50000 · ₹50k · 1.5 lakh · inr 80000
    private static final Pattern MONEY = Pattern.compile(
            "(?:₹|rs\\.?|inr)\\s*(\\d[\\d,]*(?:\\.\\d+)?)\\s*(k|lakh|lakhs|lac|crore|cr)?"
            + "|(\\d[\\d,]*(?:\\.\\d+)?)\\s*(k|lakh|lakhs|lac|crore|cr)?\\s*"
            + "(?:rupees|rs\\b|inr|(?:a|per)\\s+month|/\\s*month)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern HEIGHT = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(?:ft|feet|foot)\\s*(?:of\\s*)?(?:clear\\s*)?(?:height|clearance|ceiling|high)"
            + "|(?:height|clearance|ceiling)\\s*(?:of\\s*)?(\\d+(?:\\.\\d+)?)\\s*(?:ft|feet|foot)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern PALLETS = Pattern.compile(
            "(\\d[\\d,]*)\\s*pallets?", Pattern.CASE_INSENSITIVE);

    private static final Pattern MONTHS = Pattern.compile(
            "(\\d+)[\\s-]*months?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WEEKS = Pattern.compile(
            "(\\d+)[\\s-]*weeks?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DAYS = Pattern.compile(
            "(\\d+)[\\s-]*days?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern YEARS = Pattern.compile(
            "(\\d+)[\\s-]*years?\\b", Pattern.CASE_INSENSITIVE);

    private static final List<String> NUMBER_WORDS = List.of("zero", "one", "two", "three",
            "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve");

    /**
     * A month only counts as a date when it is used as one: "from March",
     * "in May 2028", "15 June". On its own "may" is usually just a verb.
     */
    private static final Pattern START_MONTH = Pattern.compile(
            "(?:\\b(?:from|in|by|starting|beginning|early|mid|late)\\s+|\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+)"
            + "(january|february|march|april|may|june|july|august|september|october|november|december)\\b"
            + "(?:\\s+(20\\d{2}))?");

    /** "without CCTV", "no hazardous goods": said, but not asked for. */
    private static final Pattern NEGATED = Pattern.compile(
            "\\b(?:no|not|without|don't need|do not need|doesn't need)\\s+(?:an?\\s+|any\\s+)?[\\w-]+");

    /** Words people actually use, mapped to the goods codes the database holds. */
    private static final Map<String, List<String>> GOODS_WORDS = Map.ofEntries(
            Map.entry("AGRI_PRODUCE", List.of("agricultural", "agri produce", "grain", "grains", "rice", "wheat", "pulses", "crops", "harvest")),
            Map.entry("AUTO_PARTS", List.of("automotive", "auto parts", "spare parts", "car parts", "tyres", "tires", "vehicle parts")),
            Map.entry("BUILDING_MATERIALS", List.of("building materials", "cement", "tiles", "construction material", "sanitaryware")),
            Map.entry("CHEMICALS_NON_HAZ", List.of("nonhazardous chemicals", "industrial chemicals", "solvents", "paints", "adhesives")),
            Map.entry("COLD_PHARMA", List.of("cold chain pharma", "cold-chain", "vaccine", "vaccines", "biologics", "insulin")),
            Map.entry("ECOMMERCE_MIXED", List.of("ecommerce", "e-commerce", "online orders", "fulfilment", "fulfillment", "parcels", "mixed stock")),
            Map.entry("ELECTRONICS", List.of("electronics", "electronic", "appliances", "gadgets", "components", "consumer electronics")),
            Map.entry("FROZEN_GOODS", List.of("frozen", "ice cream", "frozen food", "deep freeze")),
            Map.entry("FURNITURE", List.of("furniture", "furnishings", "mattresses", "sofas")),
            Map.entry("HAZARDOUS_CHEMICALS", List.of("hazardous chemicals", "hazmat", "flammable", "corrosive", "explosive", "toxic", "dangerous goods")),
            Map.entry("MACHINERY", List.of("machinery", "machines", "equipment", "heavy equipment", "industrial equipment")),
            Map.entry("PACKAGED_FOOD", List.of("packaged food", "fmcg", "groceries", "grocery", "snacks", "packaged goods", "consumer goods", "dry food", "spices", "sugar", "flour")),
            Map.entry("PACKAGED_GARMENTS", List.of("garments", "garment", "apparel", "clothing", "readymade")),
            Map.entry("PAPER_PRINTING", List.of("paper", "printing", "documents", "records", "archive", "archives", "stationery", "books")),
            Map.entry("PERISHABLE_FOOD", List.of("perishable", "fresh produce", "dairy", "vegetables", "fruit", "fruits", "meat", "seafood")),
            Map.entry("PHARMACEUTICALS", List.of("pharma", "pharmaceutical", "pharmaceuticals", "medicine", "medicines", "drugs")),
            Map.entry("PLASTICS", List.of("plastics", "polymer", "polymers", "plastic granules", "resin")),
            Map.entry("TEXTILES_RAW", List.of("textile", "textiles", "fabric", "yarn", "cotton", "raw textiles")));

    /** Facility codes and the phrases that ask for them. */
    private static final Map<String, List<String>> FACILITY_WORDS = Map.ofEntries(
            Map.entry("CCTV", List.of("cctv", "camera", "cameras", "surveillance", "monitored")),
            Map.entry("SECURITY_PERSONNEL", List.of("security staff", "security personnel", "guard", "guards", "watchman", "24x7 security", "24/7 security", "round the clock security")),
            Map.entry("GATED_PREMISES", List.of("gated", "gated premises", "walled compound", "secure compound")),
            Map.entry("FIRE_SAFETY", List.of("fire safety", "sprinkler", "sprinklers", "fire suppression", "fire alarm", "fire noc")),
            Map.entry("LOADING_DOCK", List.of("loading dock", "dock", "docks", "loading bay", "truck dock")),
            Map.entry("TRUCK_ACCESS", List.of("truck access", "heavy truck", "trailer access", "container truck", "40 ft truck")),
            Map.entry("FORKLIFT", List.of("forklift", "fork lift", "forklifts", "material handling")),
            Map.entry("PALLET_RACKING", List.of("pallet racking", "racking", "racks", "selective racking")),
            Map.entry("SHELVING", List.of("shelving", "shelves", "bins")),
            Map.entry("POWER_BACKUP", List.of("power backup", "generator", "dg set", "backup power", "ups")),
            Map.entry("ELECTRICITY", List.of("power supply", "three phase", "3 phase", "electricity")),
            Map.entry("TEMPERATURE_CONTROL", List.of("cold storage", "cold-storage", "refrigerated", "chilled", "temperature controlled", "temperature-controlled", "climate controlled", "climate-controlled", "cold chain", "reefer")),
            Map.entry("HUMIDITY_CONTROL", List.of("humidity controlled", "humidity-controlled", "dehumidified", "moisture controlled", "low humidity")),
            Map.entry("HAZMAT_CERTIFIED", List.of("hazmat certified", "hazardous certified", "hazardous goods licence", "hazardous goods license")),
            Map.entry("WEIGHBRIDGE", List.of("weighbridge", "weigh bridge", "weighing")),
            Map.entry("PEST_CONTROL", List.of("pest control", "fumigation", "pest-free")),
            Map.entry("PARKING", List.of("parking", "truck parking", "vehicle parking")),
            Map.entry("OFFICE_SPACE", List.of("office space", "cabin", "desk space")),
            Map.entry("INTERNET", List.of("internet", "broadband", "wifi", "wi-fi", "connectivity")),
            Map.entry("WATER", List.of("water supply", "water connection")));

    private static final List<String> TEMPERATURE_WORDS = List.of(
            "cold storage", "cold-storage", "refrigerated", "chilled", "frozen",
            "temperature controlled", "temperature-controlled", "climate controlled",
            "climate-controlled", "cold chain", "reefer");

    private static final List<String> HUMIDITY_WORDS = List.of(
            "humidity controlled", "humidity-controlled", "dehumidified",
            "moisture controlled", "dry environment", "low humidity");

    private static final List<String> HAZMAT_WORDS = List.of(
            "hazardous", "hazmat", "flammable", "corrosive", "explosive",
            "dangerous goods", "toxic");

    private static final List<String> FORKLIFT_WORDS = List.of(
            "forklift", "forklifts", "palletised", "palletized", "pallets",
            "heavy load", "heavy goods");

    @Override
    public ExtractionSource source() {
        return ExtractionSource.RULE_BASED;
    }

    @Override
    public boolean isAvailable() {
        return true;   // it has no dependencies, which is the point of it
    }

    @Override
    public ExtractedRequirement extract(String text, Vocabulary vocabulary) {
        String raw = text == null ? "" : text.trim();
        String lower = numerals(raw.toLowerCase(Locale.ROOT));
        // What is wanted, with "non-hazardous" kept apart from "hazardous".
        String wanted = NEGATED.matcher(lower.replaceAll("non[\\s-]?hazardous", "nonhazardous"))
                .replaceAll(" ");
        ExtractedRequirement.Builder b =
                ExtractedRequirement.builder(raw, ExtractionSource.RULE_BASED);

        readCity(lower, vocabulary, b);
        readArea(lower, b);
        readBudget(lower, b);
        readHeight(lower, b);
        readPallets(lower, b);
        readGoods(wanted, vocabulary, b);
        readFacilities(wanted, vocabulary, b);
        readFlags(wanted, b);
        readDates(lower, b);

        return b.build();
    }

    /* ----------------------------------------------------------------- */

    private void readCity(String lower, Vocabulary vocabulary, ExtractedRequirement.Builder b) {
        String found = null;
        for (String city : vocabulary.cities()) {
            if (containsWord(lower, city.toLowerCase(Locale.ROOT))) {
                found = city;
                break;
            }
        }
        if (found != null) {
            b.city(found);
        } else {
            b.unknown("Which city you need space in");
        }
    }

    private void readArea(String lower, ExtractedRequirement.Builder b) {
        Matcher m = AREA.matcher(lower);
        if (m.find()) {
            b.areaSqft(number(m.group(1)));
            return;
        }
        b.unknown("How much floor area you need, in square feet");
    }

    private void readBudget(String lower, ExtractedRequirement.Builder b) {
        Matcher m = MONEY.matcher(lower);
        if (!m.find()) {
            return;
        }
        String digits = m.group(1) != null ? m.group(1) : m.group(3);
        String scale = m.group(1) != null ? m.group(2) : m.group(4);
        if (digits == null) {
            return;
        }
        if (lower.substring(m.end()).matches("(?s)\\s*(?:per|/|a)\\s*(?:sq|square).*")) {
            b.unknown("Your total monthly budget: a rate per sq ft was given, which is not a total");
            return;
        }
        BigDecimal amount = number(digits);
        if (scale != null) {
            amount = switch (scale.toLowerCase(Locale.ROOT)) {
                case "k" -> amount.multiply(new BigDecimal("1000"));
                case "lakh", "lakhs", "lac" -> amount.multiply(new BigDecimal("100000"));
                case "crore", "cr" -> amount.multiply(new BigDecimal("10000000"));
                default -> amount;
            };
        }
        b.monthlyBudget(amount.setScale(2, RoundingMode.HALF_UP));
        if (!lower.contains("month") && !lower.contains("per month") && !lower.contains("/month")) {
            b.assumption("Read ₹" + amount.setScale(0, RoundingMode.HALF_UP)
                    + " as a monthly budget, since no period was given.");
        }
    }

    private void readHeight(String lower, ExtractedRequirement.Builder b) {
        Matcher m = HEIGHT.matcher(lower);
        if (m.find()) {
            String v = m.group(1) != null ? m.group(1) : m.group(2);
            b.minHeightFt(number(v));
        }
    }

    private void readPallets(String lower, ExtractedRequirement.Builder b) {
        Matcher m = PALLETS.matcher(lower);
        if (m.find()) {
            b.palletCount(number(m.group(1)).intValue());
        }
    }

    private void readGoods(String lower, Vocabulary vocabulary, ExtractedRequirement.Builder b) {
        boolean any = false;
        for (Map.Entry<String, List<String>> e : GOODS_WORDS.entrySet()) {
            if (!vocabulary.hasGoods(e.getKey())) {
                continue;   // the database does not offer this category
            }
            for (String word : e.getValue()) {
                if (containsWord(lower, word)) {
                    b.goods(e.getKey());
                    any = true;
                    break;
                }
            }
        }
        if (!any) {
            b.unknown("What you plan to store");
        }
    }

    private void readFacilities(String lower, Vocabulary vocabulary, ExtractedRequirement.Builder b) {
        for (Map.Entry<String, List<String>> e : FACILITY_WORDS.entrySet()) {
            if (!vocabulary.hasFacility(e.getKey())) {
                continue;
            }
            for (String word : e.getValue()) {
                if (containsWord(lower, word)) {
                    b.facility(e.getKey());
                    break;
                }
            }
        }
    }

    private void readFlags(String lower, ExtractedRequirement.Builder b) {
        if (anyOf(lower, TEMPERATURE_WORDS)) {
            b.temperatureControlled(true);
        }
        if (anyOf(lower, HUMIDITY_WORDS)) {
            b.humidityControlled(true);
        }
        if (anyOf(lower, HAZMAT_WORDS)) {
            b.hazardous(true);
        }
        if (anyOf(lower, FORKLIFT_WORDS)) {
            b.needsForklift(true);
        }
    }

    /**
     * Dates are the field people are vaguest about, so a duration with no start
     * is taken to begin next Monday, and that is said out loud rather than
     * quietly assumed.
     */
    private void readDates(String lower, ExtractedRequirement.Builder b) {
        LocalDate today = LocalDate.now();
        Long days = durationDays(lower);
        LocalDate start = explicitStart(lower, today);

        if (days == null && start == null) {
            b.unknown("When you need the space, and for how long");
            return;
        }
        if (days == null) {
            b.unknown("How long you need the space for");
            b.startDate(start);
            return;
        }
        if (start == null) {
            start = nextMonday(today);
            b.assumption("No start date was given, so this searches from "
                    + start + ", the coming Monday.");
        }
        b.startDate(start);
        b.endDate(start.plusDays(days - 1));
    }

    private Long durationDays(String lower) {
        Matcher m = YEARS.matcher(lower);
        if (m.find()) {
            return Long.parseLong(m.group(1)) * 365L;
        }
        m = MONTHS.matcher(lower);
        if (m.find()) {
            return Long.parseLong(m.group(1)) * 30L;
        }
        m = WEEKS.matcher(lower);
        if (m.find()) {
            return Long.parseLong(m.group(1)) * 7L;
        }
        m = DAYS.matcher(lower);
        if (m.find()) {
            return Long.parseLong(m.group(1));
        }
        return null;
    }

    private LocalDate explicitStart(String lower, LocalDate today) {
        if (lower.contains("today") || lower.contains("immediately")
                || lower.contains("right away") || lower.contains("asap")) {
            return today;
        }
        if (lower.contains("tomorrow")) {
            return today.plusDays(1);
        }
        if (lower.contains("next month")) {
            return today.plusMonths(1).withDayOfMonth(1);
        }
        Matcher m = START_MONTH.matcher(lower);
        if (m.find()) {
            java.time.Month month = java.time.Month.valueOf(m.group(2).toUpperCase(Locale.ROOT));
            int year = m.group(3) != null ? Integer.parseInt(m.group(3)) : today.getYear();
            java.time.YearMonth when = java.time.YearMonth.of(year, month);
            int day = m.group(1) == null ? 1 : Math.max(1, Math.min(when.lengthOfMonth(),
                    Integer.parseInt(m.group(1))));
            LocalDate candidate = when.atDay(day);
            if (m.group(1) == null && when.equals(java.time.YearMonth.from(today))) {
                return today;   // "in December", said in December
            }
            return m.group(3) == null && candidate.isBefore(today)
                    ? candidate.plusYears(1) : candidate;
        }
        return null;
    }

    private static LocalDate nextMonday(LocalDate from) {
        return from.with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY));
    }

    private static boolean anyOf(String haystack, List<String> needles) {
        return needles.stream().anyMatch(n -> containsWord(haystack, n));
    }

    /** Avoids "pune" matching inside a longer word. */
    private static boolean containsWord(String haystack, String word) {
        int i = haystack.indexOf(word);
        while (i >= 0) {
            boolean leftOk = i == 0 || !Character.isLetterOrDigit(haystack.charAt(i - 1));
            int end = i + word.length();
            boolean rightOk = end >= haystack.length() || !Character.isLetterOrDigit(haystack.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            i = haystack.indexOf(word, i + 1);
        }
        return false;
    }

    /** "six months" to "6 months", for periods only. */
    private static String numerals(String text) {
        String out = text;
        for (int i = 1; i < NUMBER_WORDS.size(); i++) {
            out = out.replaceAll("\\b" + NUMBER_WORDS.get(i) + "(?=[\\s-]+(?:day|week|month|year))",
                    String.valueOf(i));
        }
        return out;
    }

    private static BigDecimal number(String digits) {
        return new BigDecimal(digits.replace(",", ""));
    }
}
