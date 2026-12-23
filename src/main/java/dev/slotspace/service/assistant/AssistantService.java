package dev.slotspace.service.assistant;

import dev.slotspace.domain.enums.Role;
import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.ai.ExtractionSource;
import dev.slotspace.service.ai.RequirementExtractionService;
import dev.slotspace.service.assistant.Conversation.Link;
import dev.slotspace.service.assistant.Conversation.Section;
import dev.slotspace.service.assistant.Conversation.Turn;
import dev.slotspace.service.assistant.Plan.Asked;
import dev.slotspace.service.assistant.Plan.Listed;
import dev.slotspace.service.assistant.Plan.Step;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The storage assistant: a question in, an answer from our own records out.
 *
 * <ol>
 *   <li>Work out what the question is about. A language model does this when one
 *       is connected, keywords when not, and the page says which.</li>
 *   <li>Look it up and write the answer in Java ({@link AnswerWriter},
 *       {@link HelpLibrary}). No model takes part in this step.</li>
 * </ol>
 *
 * <p>Not transactional, so a slow model never holds a database connection.
 */
@Service
public class AssistantService {

    public static final int LONGEST_QUESTION = 500;
    private static final int PER_MINUTE = 20;
    private static final int EARLIER_SENT = 4;
    private static final int MOST_IN_CITY = 5;
    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    private final ModelPlanner model;
    private final KeywordPlanner keywords;
    private final RequirementExtractionService extraction;
    private final AnswerWriter writer;
    private final HelpLibrary help;
    private final Map<Long, Deque<Instant>> recent = new ConcurrentHashMap<>();

    public AssistantService(ModelPlanner model, KeywordPlanner keywords, RequirementExtractionService extraction,
                            AnswerWriter writer, HelpLibrary help) {
        this.model = model;
        this.keywords = keywords;
        this.extraction = extraction;
        this.writer = writer;
        this.help = help;
    }

    public boolean isModelConnected() {
        return extraction.isModelConfigured();
    }

    /** The listed warehouse with this slug, for a conversation opened from its page. */
    public Optional<Listed> listed(String slug) {
        return writer.listed().stream().filter(w -> w.slug().equals(slug)).findFirst();
    }

    /** False once someone has asked more than a person could read in a minute. */
    public boolean mayAsk(Long userId) {
        Instant now = Instant.now();
        boolean[] allowed = {false};
        recent.compute(userId, (id, times) -> {
            Deque<Instant> t = times == null ? new ArrayDeque<>() : times;
            t.removeIf(x -> x.isBefore(now.minusSeconds(60)));
            if (t.size() < PER_MINUTE) {
                t.addLast(now);
                allowed[0] = true;
            }
            return t;
        });
        if (recent.size() > 10_000) {
            recent.values().removeIf(t -> t.isEmpty() || t.peekLast().isBefore(now.minusSeconds(60)));
        }
        return allowed[0];
    }

    public Conversation ask(Conversation before, String question, Long userId, Role role) {
        String text = question.strip();
        // "How much space?" answered with just "1,200" means square feet.
        if (before.needArea() && text.matches("(?i)(about|around|roughly|maybe|say|~)?\\s*\\d[\\d,]*\\.?")) {
            text = text.replaceAll("\\.$", "") + " sq ft";
        }
        List<Listed> listed = writer.listed();
        List<Listed> focus = before.focus().stream().filter(listed::contains).toList();
        List<String> earlier = before.turns().stream().map(Turn::question).toList();
        Asked asked = new Asked(text, listed, focus,
                earlier.subList(Math.max(0, earlier.size() - EARLIER_SENT), earlier.size()),
                before.search() != null);

        ExtractionSource by = ExtractionSource.RULE_BASED;
        ExtractedRequirement read = null;
        Plan plan = null;
        if (isModelConnected()) {
            try {
                plan = model.plan(asked);
                by = ExtractionSource.LANGUAGE_MODEL;
                if (plan.steps().stream().anyMatch(s -> s.topic().readsRequirement())) {
                    read = extraction.extract(text);
                    if (!read.source().isLive()) {
                        by = ExtractionSource.RULE_BASED_AFTER_FAILURE;
                    }
                }
            } catch (RuntimeException e) {
                log.warn("The language model could not plan an answer, using keywords: {}", e.toString());
                by = ExtractionSource.RULE_BASED_AFTER_FAILURE;
                plan = null;
            }
        }
        if (read == null) {
            read = extraction.extractLocally(text);
        }
        if (plan == null) {
            plan = keywords.plan(asked, read);
        }

        List<Section> sections = new ArrayList<>();
        List<Listed> about = focus;
        ExtractedRequirement search = before.search();
        boolean needArea = false;
        for (Step step : plan.steps()) {
            List<Listed> on = step.warehouses().stream().limit(AnswerWriter.SHOWN).toList();
            // "Can I store garments in Pune?" is about Pune, not about anywhere.
            String city = read.city();
            List<Listed> inCity = !on.isEmpty() || city == null || step.topic() == Topic.RECOMMEND ? List.of()
                    : listed.stream().filter(w -> w.city().equalsIgnoreCase(city)).toList();
            if (step.topic().readsRequirement() && !inCity.isEmpty()) {
                on = step.topic() == Topic.GOODS ? inCity : inCity.stream().limit(MOST_IN_CITY).toList();
            }
            switch (step.topic()) {
                case RECOMMEND -> {
                    AnswerWriter.Found f = writer.recommend(read.refining(search), !read.source().isLive(), listed);
                    sections.add(f.section());
                    search = f.searched();
                    needArea = f.needArea();
                    about = f.focus();
                }
                case COMPARE -> sections.add(on.size() > 1 ? writer.compare(on) : which("Which two should I compare?",
                        "Name two or three warehouses, for example \"compare %s and %s\".", listed));
                case GOODS -> sections.add(writer.goods(on, read));
                case FACILITIES -> sections.add(!on.isEmpty() || !read.facilityCodes().isEmpty()
                        || !read.hardFacilityCodes().isEmpty()
                        ? writer.facilities(on, read, extraction.vocabulary()) : whichOne(listed));
                case AVAILABILITY -> sections.add(on.isEmpty() ? whichOne(listed) : writer.availability(on, read));
                case PRICE -> sections.add(on.isEmpty() ? whichOne(listed)
                        : writer.prices(on.size() > step.warehouses().size() ? on : step.warehouses(), read));
                case MY_BOOKINGS -> sections.add(writer.bookings(userId, role));
                case HELP -> step.articles().stream().map(help::find).flatMap(Optional::stream).forEach(a ->
                        sections.add(a.link() == null ? Section.say(a.question(), a.answer())
                                : Section.say(a.question(), a.answer()).with(new Link(a.linkLabel(), a.link()))));
                case GREETING -> sections.add(Section.say("Hello", "Ask me about warehouses, prices, free dates, "
                        + "what you can store where, or how SlotSpace works."));
                case UNKNOWN -> sections.add(UNKNOWN);
            }
            if (inCity.size() > MOST_IN_CITY && step.topic().readsRequirement()) {
                sections.add(Section.say("There are more in " + city,
                        inCity.size() + " warehouses are listed there, and I show up to " + MOST_IN_CITY + ".")
                        .with(new Link("See all in " + city, org.springframework.web.util.UriComponentsBuilder
                                .fromPath("/explore").queryParam("city", city).toUriString())));
            }
            if (!on.isEmpty()) {
                about = on.stream().limit(AnswerWriter.SHOWN).toList();
            }
        }
        return before.plus(new Turn(question.strip(), List.copyOf(sections), by, Instant.now(),
                next(plan.steps().get(0).topic(), about, needArea)), about, search, needArea);
    }

    private static final Section UNKNOWN = Section.say("I don't have an answer to that",
            "I can only answer from SlotSpace's listings, your bookings and our help pages, and I could not match "
            + "your question to any of them. Try asking it another way, or send us a message.")
            .with(new Link("Contact us", "/contact"), new Link("Read the FAQ", "/faq"));

    private static Section whichOne(List<Listed> listed) {
        return which("Which warehouse?", "Tell me which one you mean, for example %s or %s. If it is not on "
                + "SlotSpace, I have no information about it.", listed);
    }

    private static Section which(String heading, String text, List<Listed> listed) {
        return listed.size() < 2 ? Section.say(heading, "Name a listed warehouse and I will look it up.")
                .with(new Link("Explore warehouses", "/explore"))
                : Section.say(heading, text.formatted(listed.get(0).name(), listed.get(1).name()))
                .with(new Link("Explore warehouses", "/explore"));
    }

    /** Questions worth asking next. Each one is something this class can answer. */
    private static List<String> next(Topic topic, List<Listed> about, boolean needArea) {
        if (needArea) {
            return List.of("500 sq ft", "1,000 sq ft", "2,000 sq ft");
        }
        if (about.size() > 1) {
            return topic == Topic.COMPARE ? List.of("Which zones are free there?", "What do they cost?")
                    : List.of("Compare these", "Which zones are free there?", "What facilities do they have?");
        }
        if (about.size() == 1) {
            return List.of(topic == Topic.FACILITIES ? "What does it cost?" : "What facilities does it have?",
                    topic == Topic.AVAILABILITY ? "What does it cost?" : "Which zones are free there?",
                    "How do I book a warehouse?");
        }
        return topic == Topic.HELP ? List.of() : starters();
    }

    public static List<String> starters() {
        return List.of("I need 1,000 sq ft for packaged garments in Ludhiana for 3 months",
                "Where can I store packaged food?", "How does fractional storage work?",
                "What is the cancellation policy?", "How do I book a warehouse?");
    }
}
