package dev.slotspace.repository;

import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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
}
