package dev.slotspace.domain;

import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@Entity
@DynamicUpdate   // a change to one thing must not write back an old status or password
@Table(name = "users")
public class User extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank
    @Email
    @Size(max = 190)
    @Column(nullable = false, unique = true, length = 190)
    private String email;

    /** BCrypt hash. A plaintext password is never stored or logged. */
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @NotBlank
    @Size(max = 160)
    @Column(name = "full_name", nullable = false, length = 160)
    private String fullName;

    @Size(max = 32)
    @Column(length = 32)
    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private UserStatus status = UserStatus.ACTIVE;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified = false;

    /** Why the account is suspended. Its owner reads this when they try to sign in. */
    @Column(name = "status_note", length = 900)
    private String statusNote;

    @Column(name = "status_changed_at")
    private Instant statusChangedAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    public String displayInitials() {
        if (fullName == null || fullName.isBlank()) {
            return "?";
        }
        String[] parts = fullName.trim().split("\\s+");
        String first = parts[0].substring(0, 1);
        String second = parts.length > 1 ? parts[parts.length - 1].substring(0, 1) : "";
        return (first + second).toUpperCase();
    }
}
