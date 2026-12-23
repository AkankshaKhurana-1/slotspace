package dev.slotspace.service.assistant;

import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.assistant.Plan.Asked;
import dev.slotspace.service.assistant.Plan.Listed;
import dev.slotspace.service.assistant.Plan.Step;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Works out what a question is about from its words. Runs when no language
 * model is connected, or when one fails, and is always labelled as doing so.
 */
@Component
public class KeywordPlanner {

    /** Words in warehouse names that are too ordinary to identify one. */
    private static final Set<String> ORDINARY = Set.of("warehouse", "warehouses", "store", "storage", "cold",
            "ambient", "industrial", "engineering", "transit", "shed", "point", "logistics", "park", "centre",
            "center", "space", "city", "north", "south", "east", "west", "godown", "facility", "goods", "food",
            "zone", "house", "depot", "unit", "best", "general", "book", "private", "limited", "india");

    private final HelpLibrary help;

    public KeywordPlanner(HelpLibrary help) {
        this.help = help;
    }

    /** @param read the goods, area and so on found in the same sentence by local rules */
    public Plan plan(Asked asked, ExtractedRequirement read) {
        String q = words(asked.text());
        List<Listed> named = named(q, asked.listed(), read.city());
        boolean anywhere = has(q, "which warehouse", "which warehouses", "any warehouse", "any warehouses",
                "all warehouses", "anywhere", "where can i", "who accepts", "which ones");
        List<Listed> about = !named.isEmpty() ? named : anywhere || read.city() != null ? List.of() : asked.focus();
        boolean explicit = !named.isEmpty()
                || !asked.focus().isEmpty() && has(q, "here", "there", "it", "its", "this", "that", "they", "them",
                        "these", "those", "both");

        if (q.matches("\\s*(hi|hello|hey|namaste|good (morning|afternoon|evening)|thanks|thank you|ok|okay|great|bye)"
                + "( there| so much| a lot| very much| bye)?\\s*")) {
            return Plan.of(Topic.GREETING);
        }
        List<String> article = bestArticle(q, 2);
        if (!article.isEmpty() && named.isEmpty() && read.areaSqft() == null) {
            return new Plan(List.of(new Step(Topic.HELP, List.of(), article)));
        }
        if (has(q, "my booking", "my bookings", "my request", "my requests", "my reservation")
                && !has(q, "cancel", "refund")) {
            return Plan.of(Topic.MY_BOOKINGS);
        }
        if (has(q, "compare", "comparison", "difference", "differences", "versus", "vs")
                || has(q, "better") && (named.size() > 1 || has(q, "of these", "of them", "of the two"))) {
            return step(Topic.COMPARE, about);
        }
        // An area with no particular warehouse is somebody looking for one.
        if (read.areaSqft() != null && !explicit) {
            return Plan.of(Topic.RECOMMEND);
        }
        boolean askedFacility = !read.facilityCodes().isEmpty() || !read.hardFacilityCodes().isEmpty();
        if (has(q, "facility", "facilities", "amenities", "features", "security", "tell me about", "describe",
                "how big", "how large", "size", "dimensions", "height")
                || askedFacility && read.goodsCodes().isEmpty()) {
            return step(Topic.FACILITIES, about);
        }
        if (has(q, "available", "availability", "free", "vacant", "booked", "occupied", "vacancy")
                && !has(q, "goods are", "free to")) {
            return step(Topic.AVAILABILITY, about);
        }
        if (has(q, "price", "prices", "cost", "costs", "rent", "rate", "rates", "how much", "expensive", "cheap",
                "cheapest", "charges")) {
            return step(Topic.PRICE, about.isEmpty() && read.city() != null
                    ? asked.listed().stream().filter(w -> w.city().equalsIgnoreCase(read.city())).toList() : about);
        }
        if (has(q, "can i store", "can i keep", "store", "keep", "accept", "accepts", "allow", "allows", "allowed",
                "permitted", "suitable for", "ok for") && (!read.goodsCodes().isEmpty() || explicit
                || has(q, "can i store", "can i keep"))) {
            return step(Topic.GOODS, about);
        }
        article = bestArticle(q, 1);
        if (!article.isEmpty()) {
            return new Plan(List.of(new Step(Topic.HELP, List.of(), article)));
        }
        boolean refines = asked.searched() && (read.city() != null || read.monthlyBudget() != null
                || read.hasDates() || read.startDate() != null || !read.goodsCodes().isEmpty());
        if (refines || has(q, "best", "recommend", "recommendation", "suggest", "need", "looking for", "find",
                "requirement", "requirements", "suit", "suits")) {
            return Plan.of(Topic.RECOMMEND);
        }
        if (!read.goodsCodes().isEmpty()) {
            return step(Topic.GOODS, about);
        }
        return named.isEmpty() ? Plan.of(Topic.UNKNOWN) : step(Topic.FACILITIES, named);
    }

    private static Plan step(Topic topic, List<Listed> about) {
        return new Plan(List.of(new Step(topic, about, List.of())));
    }

    /** The article whose longest phrase appears in the question, if that phrase is long enough. */
    private List<String> bestArticle(String q, int leastWords) {
        record Hit(String id, int length, int count) {}
        return help.all().stream()
                .map(a -> {
                    List<String> found = Stream.concat(Stream.of(words(a.question())), a.ask().stream())
                            .filter(p -> has(q, p.strip())).toList();
                    return new Hit(a.id(), found.stream().mapToInt(p -> p.strip().split(" ").length).max().orElse(0),
                            found.size());
                })
                .filter(h -> h.length() >= leastWords)
                .max(Comparator.comparingInt(Hit::length).thenComparingInt(Hit::count))
                .map(h -> List.of(h.id())).orElse(List.of());
    }

    /** Warehouses mentioned by name, by locality, by a word only their name has, or as "the Pune one". */
    static List<Listed> named(String q, List<Listed> listed, String city) {
        List<Listed> found = listed.stream().filter(w -> has(q, words(w.name()).strip())
                || w.locality() != null && !w.locality().isBlank() && has(q, words(w.locality()).strip())
                || Stream.of(words(w.name() + " " + (w.locality() == null ? "" : w.locality())).strip().split(" "))
                        .filter(t -> t.length() > 3 && !ORDINARY.contains(t) && !t.equalsIgnoreCase(w.city()))
                        .filter(t -> listed.stream().filter(o -> has(words(o.name() + " " + o.locality()), t)).count() == 1)
                        .anyMatch(t -> has(q, t))).toList();
        if (found.isEmpty() && city != null) {
            String c = words(city).strip();
            if (has(q, "the " + c + " one", "the " + c + " warehouse", c + " one", c + " warehouse")) {
                found = listed.stream().filter(w -> w.city().equalsIgnoreCase(city)).toList();
            }
        }
        return found;
    }

    /** Lower case, one space between words and one at each end, so a phrase matches whole words only. */
    static String words(String text) {
        return " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip() + " ";
    }

    static boolean has(String words, String... phrases) {
        for (String p : phrases) {
            if (words.contains(" " + p + " ")) {
                return true;
            }
        }
        return false;
    }
}
