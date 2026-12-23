package dev.slotspace.repository;

import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    long countByRole(Role role);

    long countByCreatedAtAfter(Instant since);

    /** Held for the rest of the transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> lockById(@Param("id") Long id);

    /** Always in the same order, so two administrators cannot wait for each other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.role = dev.slotspace.domain.enums.Role.ADMIN order by u.id")
    List<User> lockAdmins();

    List<User> findByRoleAndStatus(Role role, UserStatus status);

    /** @return 0 when the account is not active, so must not be signed in */
    @Modifying
    @Query("""
           update User u set u.lastLoginAt = :at
           where u.id = :id and u.status = dev.slotspace.domain.enums.UserStatus.ACTIVE
           """)
    int recordSignIn(@Param("id") Long id, @Param("at") Instant at);
}
