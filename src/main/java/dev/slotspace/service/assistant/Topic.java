package dev.slotspace.service.assistant;

/** Everything the assistant can look up. A question outside these gets an honest "I don't know". */
public enum Topic {
    RECOMMEND("find or rank warehouses for what they need to store, or change an earlier search"),
    COMPARE("compare two or three particular warehouses"),
    GOODS("whether goods of some kind can be stored, in particular warehouses or anywhere"),
    FACILITIES("what facilities, security, sizes or goods a warehouse has, or a general description of it"),
    AVAILABILITY("whether a particular warehouse is free, or which zones are booked"),
    PRICE("what a particular warehouse costs, or prices in a city"),
    MY_BOOKINGS("the status of their own bookings"),
    HELP("rules, policies and how the platform works; give the matching articles"),
    GREETING("hello, thanks or goodbye, with no question"),
    UNKNOWN("anything else, or anything you are unsure of");

    private final String meaning;

    Topic(String meaning) {
        this.meaning = meaning;
    }

    public String meaning() {
        return meaning;
    }

    /** Needs the goods, area, dates or facilities read out of the sentence. */
    boolean readsRequirement() {
        return switch (this) {
            case RECOMMEND, GOODS, FACILITIES, AVAILABILITY, PRICE -> true;
            default -> false;
        };
    }
}
