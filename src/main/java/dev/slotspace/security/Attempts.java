package dev.slotspace.security;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts tries, so passwords cannot be guessed by the thousand and forms cannot
 * be flooded. A try is counted before it is made: a hundred sent at once are a
 * hundred tries. The counts live in this server's memory, so a restart forgets
 * them and a second server would keep its own.
 */
@Component
public class Attempts {

    public enum Rule {
        /** One address tried from one place. */
        SIGN_IN(5, Duration.ofMinutes(15)),
        /** One address tried from many places. Places it has signed in from before are not held to this. */
        SIGN_IN_ACCOUNT(50, Duration.ofHours(1)),
        /** Many addresses tried from one place. An office shares one, so it is generous. */
        SIGN_IN_PLACE(60, Duration.ofMinutes(15)),
        /** The password asked for again by someone signed in. */
        PASSWORD(5, Duration.ofMinutes(15)),
        FORGOT(10, Duration.ofMinutes(30)),
        RESET(20, Duration.ofMinutes(30)),
        REGISTER(20, Duration.ofHours(1)),
        CONTACT(6, Duration.ofHours(1)),
        /** Each of these can cost money at the language model. */
        AI(40, Duration.ofMinutes(10)),
        PUBLIC_API(120, Duration.ofMinutes(1));

        final int most;
        final Duration window;

        Rule(int most, Duration window) {
            this.most = most;
            this.window = window;
        }

        public int most() {
            return most;
        }
    }

    /** @param first true for the first try refused, so it is written down once and not a thousand times */
    public record Answer(boolean allowed, boolean first, Duration left) {
        public long minutes() {
            return Math.max(1, (left.toSeconds() + 59) / 60);
        }
    }

    private record Key(Rule rule, String who) {}

    private record Count(int tries, Instant until) {}

    private static final int MOST_KEYS = 100_000;

    private final Map<Key, Count> counts = new ConcurrentHashMap<>();
    private final Clock clock;

    public Attempts() {
        this(Clock.systemUTC());
    }

    Attempts(Clock clock) {
        this.clock = clock;
    }

    /** Counts one try and says whether it may go ahead. */
    public Answer take(Rule rule, String who) {
        Instant now = clock.instant();
        if (counts.size() >= MOST_KEYS) {
            forgetOld();
            if (counts.size() >= MOST_KEYS) {
                counts.clear();   // a flood from many places: better to forget than to run out of memory
            }
        }
        Count c = counts.compute(new Key(rule, who), (k, was) -> was == null || !was.until.isAfter(now)
                ? new Count(1, now.plus(rule.window))
                : new Count(Math.min(was.tries + 1, rule.most + 2), was.until));
        return new Answer(c.tries <= rule.most, c.tries == rule.most + 1, Duration.between(now, c.until));
    }

    /** It worked: the tries before it were only mistakes. */
    public void clear(Rule rule, String who) {
        counts.remove(new Key(rule, who));
    }

    /** Takes back one try that turned out to be right, and leaves the wrong ones counted. */
    public void giveBack(Rule rule, String who) {
        counts.computeIfPresent(new Key(rule, who), (k, c) -> c.tries <= 1 ? null : new Count(c.tries - 1, c.until));
    }

    @Scheduled(fixedDelay = 300_000L, initialDelay = 300_000L)
    public void forgetOld() {
        Instant now = clock.instant();
        counts.values().removeIf(c -> !c.until.isAfter(now));
    }

    int size() {
        return counts.size();
    }
}
