package dev.slotspace.service;

import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.OwnerProfileRepository;
import dev.slotspace.repository.PasswordResetTokenRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.report.AdminUserDao;
import dev.slotspace.security.Attempts;
import dev.slotspace.security.SignedInSessions;
import dev.slotspace.service.booking.BookingService;
import dev.slotspace.service.review.ListingReviewService;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Managing accounts")
class AdminUserServiceTest {

    private static final String WHY = "Sent forged documents.";

    private final AdminUserDao lookup = mock(AdminUserDao.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final BookingService booking = mock(BookingService.class);
    private final ListingReviewService listings = mock(ListingReviewService.class);
    private final SignedInSessions sessions = mock(SignedInSessions.class);
    private final AuditService audit = mock(AuditService.class);
    private final AccountMailer mailer = mock(AccountMailer.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final AdminUserService service = new AdminUserService(lookup, users, mock(OwnerProfileRepository.class),
            tokens, bookings, booking, listings, mock(AdminDashboardService.class), sessions,
            mock(NotificationService.class), audit, mailer, encoder, new Attempts());

    private final User admin = person(1L, Role.ADMIN);
    private final User other = person(2L, Role.ADMIN);
    private final User owner = person(7L, Role.OWNER);

    private User person(Long id, Role role) {
        User u = new User();
        u.setId(id);
        u.setRole(role);
        u.setFullName("Person " + id);
        u.setEmail("p" + id + "@b.test");
        return u;
    }

    @BeforeEach
    void accounts() {
        admin.setPasswordHash(encoder.encode("the admin's own"));
        when(users.lockAdmins()).thenReturn(List.of(admin, other));
        when(users.lockById(7L)).thenReturn(Optional.of(owner));
        when(users.findById(1L)).thenReturn(Optional.of(admin));
        when(lookup.counts(any())).thenReturn(new AdminUserDao.Counts(0, 3, 9, 0, 0));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clear() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    private static void commit() {
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
    }

    @Test
    void suspendingTakesDownListingsAndWithdrawsOnlyWhatIsStillUnpaid() {
        when(listings.takeDownWithOwner(7L, 1L)).thenReturn(2);
        when(bookings.findUnpaidInvolving(7L)).thenReturn(List.of(40L, 41L));
        when(booking.withdrawUnpaid(eq(40L), eq(1L), anyString())).thenReturn(true);   // 41 was paid just now
        assertThat(service.suspend(7L, WHY, 1L)).isEqualTo(new AdminUserService.Suspended(2, 1, 3));
        assertThat(owner.getStatus()).isEqualTo(UserStatus.SUSPENDED);
        assertThat(owner.getStatusNote()).isEqualTo(WHY);
        verify(booking, never()).cancel(any(), any(), any());
    }

    @Test
    void theOtherSideIsNotToldWhoOrWhy() {
        when(bookings.findUnpaidInvolving(7L)).thenReturn(List.of(40L));
        service.suspend(7L, WHY, 1L);
        verify(booking).withdrawUnpaid(eq(40L), eq(1L), org.mockito.ArgumentMatchers.argThat(
                said -> !said.contains(WHY) && !said.contains(owner.getFullName())));
    }

    @Test
    void sessionsEndOnlyOnceTheSuspensionIsCertain() {
        service.suspend(7L, WHY, 1L);
        verifyNoInteractions(sessions, mailer);
        commit();
        verify(sessions).signOut(7L, null);
    }

    @Test
    void nobodySuspendsThemselvesOrWithoutAReason() {
        assertThatThrownBy(() -> service.suspend(1L, WHY, 1L)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.suspend(7L, "  short  ", 1L)).isInstanceOf(ValidationException.class);
        assertThat(admin.isActive() && owner.isActive()).isTrue();
    }

    @Test
    void anAdministratorSuspendedAMomentAgoCanDoNothingMore() {
        admin.setStatus(UserStatus.SUSPENDED);
        assertThatThrownBy(() -> service.suspend(2L, WHY, 1L)).hasMessageContaining("no longer");
        assertThat(other.isActive()).isTrue();
    }

    @Test
    void reactivatingClearsTheReasonAndWorksOnce() {
        owner.setStatus(UserStatus.SUSPENDED);
        owner.setStatusNote(WHY);
        when(listings.returnWithOwner(7L, 1L)).thenReturn(2);
        assertThat(service.reactivate(7L, "New documents checked.", 1L)).isEqualTo(2);
        assertThat(owner.isActive()).isTrue();
        assertThat(owner.getStatusNote()).isNull();
        assertThatThrownBy(() -> service.reactivate(7L, "New documents checked.", 1L)).hasMessageContaining("not suspended");
    }

    @Test
    void anAddressChangeNeedsTheAdministratorsOwnPassword() {
        assertThatThrownBy(() -> service.changeEmail(7L, "new@b.test", "a guess", 1L))
                .isInstanceOf(ValidationException.class);
        assertThat(owner.getEmail()).isEqualTo("p7@b.test");
        verifyNoInteractions(tokens);
    }

    @Test
    void anAddressChangeEndsSessionsAndOldLinksAndTellsTheOldInbox() {
        assertThat(service.changeEmail(7L, " New@B.test ", "the admin's own", 1L)).isEqualTo("new@b.test");
        commit();
        verify(tokens).closeAll(eq(7L), any());
        verify(sessions).signOut(7L, null);
        verify(mailer).notice(eq(7L), eq("p7@b.test"), contains("changed"), anyString(), anyString());
    }

    @Test
    void anAddressInUseIsRefused() {
        when(users.existsByEmailIgnoreCase("p2@b.test")).thenReturn(true);
        assertThatThrownBy(() -> service.changeEmail(7L, "P2@b.test", "the admin's own", 1L))
                .hasMessageContaining("Another account");
    }
}
