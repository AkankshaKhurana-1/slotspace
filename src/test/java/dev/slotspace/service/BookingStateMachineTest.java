package dev.slotspace.service;

import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.service.booking.BookingStateMachine;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BookingStateMachineTest {

    private final BookingStateMachine machine = new BookingStateMachine();

    @Test
    @DisplayName("the happy path is permitted end to end")
    void happyPath() {
        assertThat(machine.canTransition(BookingStatus.REQUESTED, BookingStatus.OWNER_APPROVED)).isTrue();
        assertThat(machine.canTransition(BookingStatus.OWNER_APPROVED, BookingStatus.PAYMENT_PENDING)).isTrue();
        assertThat(machine.canTransition(BookingStatus.PAYMENT_PENDING, BookingStatus.CONFIRMED)).isTrue();
        assertThat(machine.canTransition(BookingStatus.CONFIRMED, BookingStatus.COMPLETED)).isTrue();
    }

    @Test
    @DisplayName("a booking cannot skip owner approval or payment")
    void noSkipping() {
        assertThat(machine.canTransition(BookingStatus.REQUESTED, BookingStatus.CONFIRMED)).isFalse();
        assertThat(machine.canTransition(BookingStatus.REQUESTED, BookingStatus.PAYMENT_PENDING)).isFalse();
        assertThat(machine.canTransition(BookingStatus.OWNER_APPROVED, BookingStatus.CONFIRMED)).isFalse();
    }

    @Test
    @DisplayName("a confirmed booking goes through refund review, never straight to refunded")
    void refundPath() {
        assertThat(machine.canTransition(BookingStatus.CONFIRMED, BookingStatus.REFUND_PENDING)).isTrue();
        assertThat(machine.canTransition(BookingStatus.CONFIRMED, BookingStatus.REFUNDED)).isFalse();
        assertThat(machine.canTransition(BookingStatus.REFUND_PENDING, BookingStatus.REFUNDED)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class,
            names = {"COMPLETED", "REJECTED", "CANCELLED", "REFUNDED", "EXPIRED"})
    @DisplayName("terminal statuses accept no further transition")
    void terminalStatesAreFinal(BookingStatus terminal) {
        assertThat(terminal.isTerminal()).isTrue();
        assertThat(machine.nextStates(terminal)).isEmpty();
        for (BookingStatus to : BookingStatus.values()) {
            assertThat(machine.canTransition(terminal, to)).isFalse();
        }
    }

    @Test
    @DisplayName("only the statuses that hold a zone are marked as holding")
    void holdingStatuses() {
        assertThat(BookingStatus.REQUESTED.holdsZone()).isFalse();
        assertThat(BookingStatus.OWNER_APPROVED.holdsZone()).isTrue();
        assertThat(BookingStatus.PAYMENT_PENDING.holdsZone()).isTrue();
        assertThat(BookingStatus.CONFIRMED.holdsZone()).isTrue();
        assertThat(BookingStatus.COMPLETED.holdsZone()).isTrue();
        assertThat(BookingStatus.CANCELLED.holdsZone()).isFalse();
        assertThat(BookingStatus.REJECTED.holdsZone()).isFalse();
    }

    @Test
    @DisplayName("an illegal transition is refused with a readable message")
    void assertTransitionThrows() {
        assertThatThrownBy(() ->
                machine.assertTransition(BookingStatus.CANCELLED, BookingStatus.CONFIRMED))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("cannot move from CANCELLED to CONFIRMED");
    }
}
