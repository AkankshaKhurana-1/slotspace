package dev.slotspace.service;

import dev.slotspace.domain.OwnerProfile;
import dev.slotspace.domain.PasswordResetToken;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.dto.request.ProfileForm;
import dev.slotspace.repository.OwnerProfileRepository;
import dev.slotspace.repository.PasswordResetTokenRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.security.Attempts;
import dev.slotspace.security.SignedInSessions;
import dev.slotspace.support.Hashes;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Profile and password")
class AccountServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final OwnerProfileRepository owners = mock(OwnerProfileRepository.class);
    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final NotificationService notices = mock(NotificationService.class);
    private final AuditService audit = mock(AuditService.class);
    private final WarehouseRepository warehouses = mock(WarehouseRepository.class);
    private final SignedInSessions sessions = mock(SignedInSessions.class);
    private final AccountMailer mailer = mock(AccountMailer.class);
    private final AccountService service = new AccountService(users, owners, tokens, encoder, notices, audit,
            warehouses, sessions, mailer, new Attempts());
    private final User user = new User();
    private final OwnerProfile business = new OwnerProfile();

    @BeforeEach
    void someone() {
        user.setId(7L);
        user.setEmail("a@b.test");
        user.setFullName("Old Name");
        user.setRole(Role.OWNER);
        user.setPasswordHash(encoder.encode("the old password"));
        business.setUser(user);
        business.setCompanyName("Old Co");
        business.setVerified(true);
        when(users.findById(7L)).thenReturn(Optional.of(user));
        when(users.findByEmailIgnoreCase("a@b.test")).thenReturn(Optional.of(user));
        when(owners.findByUserId(7L)).thenReturn(Optional.of(business));
    }

    @Test
    void aChangedPasswordEndsEveryOtherSessionAndResetLink() {
        when(sessions.signOut(7L, "here")).thenReturn(2);
        assertThat(service.changePassword(7L, "the old password", "a brand new one", "here")).isEqualTo(2);
        assertThat(encoder.matches("a brand new one", user.getPasswordHash())).isTrue();
        verify(tokens).closeAll(eq(7L), any());
    }

    @Test
    void aWrongOrRepeatedPasswordChangesNothing() {
        String before = user.getPasswordHash();
        assertThatThrownBy(() -> service.changePassword(7L, "a guess", "a brand new one", "here"))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.changePassword(7L, "the old password", "the old password", "here"))
                .isInstanceOf(ValidationException.class);
        assertThat(user.getPasswordHash()).isEqualTo(before);
        verify(sessions, never()).signOut(any(), any());
    }

    @Test
    void administratorsHearWhenALiveOwnersBusinessChanges() {
        when(warehouses.existsByOwnerIdAndStatus(7L, WarehouseStatus.VERIFIED)).thenReturn(true);
        service.updateProfile(7L, form("Old Name", "New Co"));
        assertThat(business.getCompanyName()).isEqualTo("New Co");
        assertThat(business.isVerified()).isFalse();
        verify(notices).notifyAdmins(eq(NotificationType.OWNER_DETAILS_CHANGED), anyString(),
                contains("Old Co to New Co"), anyString());
    }

    @Test
    void theyDoNotHearAboutAPhoneOrAnOwnerWithNothingLive() {
        service.updateProfile(7L, form("New Name", "Old Co"));
        assertThat(user.getFullName()).isEqualTo("New Name");
        assertThat(business.isVerified()).isTrue();
        service.updateProfile(7L, form("New Name", "New Co"));
        verify(notices, never()).notifyAdmins(any(), any(), any(), any());
    }

    @Test
    void aCustomerCannotGiveThemselvesACompany() {
        user.setRole(Role.CUSTOMER);
        service.updateProfile(7L, form("Old Name", "New Co"));
        verify(owners, never()).save(any());
        assertThat(business.getCompanyName()).isEqualTo("Old Co");
    }

    @Test
    void aResetIsEmailedOnlyWhenEmailWorksAndNotTwiceInAMinute() {
        service.beginPasswordReset("a@b.test", null);
        verify(mailer, never()).send(any(), any(), any(), anyInt());

        when(notices.isEmailConfigured()).thenReturn(true);
        String raw = service.beginPasswordReset("a@b.test", null).orElseThrow();
        verify(mailer).send(7L, "a@b.test", raw, 45);

        when(tokens.existsByUserIdAndUsedAtIsNullAndCreatedAtAfter(eq(7L), any())).thenReturn(true);
        assertThat(service.beginPasswordReset("a@b.test", null)).isEmpty();
    }

    @Test
    void aCompletedResetSignsOutEverywhere() {
        PasswordResetToken t = new PasswordResetToken();
        t.setUser(user);
        t.setExpiresAt(Instant.now().plusSeconds(60));
        when(tokens.findByTokenHash(Hashes.sha256("raw"))).thenReturn(Optional.of(t));
        service.completePasswordReset("raw", "a brand new one");
        verify(sessions).signOut(7L, null);
        verify(tokens).closeAll(eq(7L), any());
    }

    private static ProfileForm form(String name, String company) {
        ProfileForm f = new ProfileForm();
        f.setFullName(name);
        f.setCompanyName(company);
        return f;
    }
}
