package dev.slotspace.service.assistant;

import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.ai.ExtractionSource;
import dev.slotspace.service.assistant.Plan.Listed;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;

/**
 * One person's conversation. It lives in their session only: it is not written
 * to the database, and it ends when they sign out.
 *
 * @param focus    the warehouses being talked about
 * @param search   the last search made, so "what about Pune?" can refine it
 * @param needArea true when the last answer asked how much space is needed
 */
public record Conversation(List<Turn> turns, List<Listed> focus, ExtractedRequirement search, boolean needArea)
        implements Serializable {

    private static final int KEPT = 20;

    public record Link(String label, String href) implements Serializable {}

    public record Card(String title, String subtitle, String href, List<String> lines, List<String> warnings)
            implements Serializable {}

    public record Table(List<String> head, List<List<String>> rows) implements Serializable {}

    /** One part of an answer. Everything in it was read from the records or the help pages. */
    public record Section(String heading, List<String> text, List<Card> cards, Table table, List<Link> links)
            implements Serializable {
        static Section say(String heading, String... text) {
            return new Section(heading, List.of(text), List.of(), null, List.of());
        }

        Section with(Link... links) {
            return new Section(heading, text, cards, table, List.of(links));
        }
    }

    /** @param understoodBy who worked out what was being asked, which the page always shows */
    public record Turn(String question, List<Section> sections, ExtractionSource understoodBy, Instant at,
                       List<String> next) implements Serializable {}

    public static Conversation fresh() {
        return new Conversation(List.of(), List.of(), null, false);
    }

    public Conversation about(Listed warehouse) {
        return new Conversation(turns, List.of(warehouse), search, needArea);
    }

    Conversation plus(Turn turn, List<Listed> focus, ExtractedRequirement search, boolean needArea) {
        List<Turn> all = new java.util.ArrayList<>(turns);
        all.add(turn);
        return new Conversation(List.copyOf(all.subList(Math.max(0, all.size() - KEPT), all.size())),
                focus, search, needArea);
    }
}
