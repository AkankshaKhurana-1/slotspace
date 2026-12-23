package dev.slotspace.security;

import dev.slotspace.security.Attempts.Answer;
import dev.slotspace.security.Attempts.Rule;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class AttemptsTest {

    private Instant now = Instant.parse("2026-12-24T06:00:00Z");
    private final Attempts attempts = new Attempts(new Clock() {
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    });

    private Answer take(int times) {
        return IntStream.range(0, times).mapToObj(i -> attempts.take(Rule.SIGN_IN, "a")).reduce((x, y) -> y).orElseThrow();
    }

    @Test
    void allowsTheLimitAndRefusesTheNext() {
        assertThat(take(5).allowed()).isTrue();
        Answer sixth = take(1);
        assertThat(sixth.allowed()).isFalse();
        assertThat(sixth.minutes()).isEqualTo(15);
        assertThat(attempts.take(Rule.SIGN_IN, "b").allowed()).isTrue();
        assertThat(attempts.take(Rule.PASSWORD, "a").allowed()).isTrue();
    }

    @Test
    void saysOnlyOnceThatItIsTheFirstRefusal() {
        take(5);
        assertThat(IntStream.range(0, 50).filter(i -> take(1).first()).count()).isEqualTo(1);
    }

    @Test
    void waitingIsNotMadeLongerByTryingAgain() {
        take(6);
        now = now.plus(Duration.ofMinutes(14));
        assertThat(take(3).minutes()).isEqualTo(1);
        now = now.plus(Duration.ofMinutes(1));
        assertThat(take(1).allowed()).isTrue();
    }

    @Test
    void aRightAnswerForgivesTheWrongOnes() {
        take(5);
        attempts.clear(Rule.SIGN_IN, "a");
        assertThat(take(5).allowed()).isTrue();
    }

    @Test
    void givingOneBackLeavesTheOthersCounted() {
        take(4);
        attempts.giveBack(Rule.SIGN_IN, "a");
        assertThat(take(2).allowed()).isTrue();
        assertThat(take(1).allowed()).isFalse();
    }

    @Test
    void manyAtOnceAreAllCounted() {
        AtomicInteger let = new AtomicInteger();
        IntStream.range(0, 500).parallel().forEach(i -> {
            if (attempts.take(Rule.SIGN_IN, "a").allowed()) {
                let.incrementAndGet();
            }
        });
        assertThat(let).hasValue(5);
    }

    @Test
    void oldCountsAreForgotten() {
        take(1);
        now = now.plus(Duration.ofHours(2));
        attempts.forgetOld();
        assertThat(attempts.size()).isZero();
    }

    @Test
    void oneHomeIsOnePlace() {
        assertThat(Place.of("2001:db8:1:2:aaaa::1")).isEqualTo(Place.of("2001:db8:1:2:bbbb:1:2:3"));
        assertThat(Place.of("2001:db8:1:3::1")).isNotEqualTo(Place.of("2001:db8:1:2::1"));
        assertThat(Place.of("203.0.113.9")).isEqualTo("203.0.113.9");
    }
}
