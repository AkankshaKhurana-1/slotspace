package dev.slotspace.config;

import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.service.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Nobody can register as an administrator, so a new installation needs its first
 * one from the server's own settings. They are read only while there is none.
 */
@Component
@Order(100)
@Profile("!test")
public class FirstAdministrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FirstAdministrator.class);
    static final int SHORTEST = 12;

    private final SlotSpaceProperties properties;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AuditService audit;

    public FirstAdministrator(SlotSpaceProperties properties, UserRepository users, PasswordEncoder encoder,
                              AuditService audit) {
        this.properties = properties;
        this.users = users;
        this.encoder = encoder;
        this.audit = audit;
    }

    @Override
    public void run(ApplicationArguments args) {
        String email = properties.getAdmin().getEmail().strip().toLowerCase(Locale.ROOT);
        String password = properties.getAdmin().getPassword();
        if (users.existsByRole(Role.ADMIN)) {
            if (!password.isBlank()) {
                log.info("There is an administrator already. SLOTSPACE_ADMIN_PASSWORD is not used and can be removed.");
            }
            return;
        }
        if (email.isBlank() || password.isBlank()) {
            log.warn("There is no administrator, so no listing can be approved. Set SLOTSPACE_ADMIN_EMAIL and "
                    + "SLOTSPACE_ADMIN_PASSWORD and start again.");
            return;
        }
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw new IllegalStateException("SLOTSPACE_ADMIN_EMAIL is not an email address.");
        }
        if (password.length() < SHORTEST || password.length() > 72) {
            throw new IllegalStateException("SLOTSPACE_ADMIN_PASSWORD must have " + SHORTEST + " to 72 characters.");
        }
        if (users.existsByEmailIgnoreCase(email)) {
            throw new IllegalStateException("SLOTSPACE_ADMIN_EMAIL belongs to a customer or an owner. Use another address.");
        }
        User admin = new User();
        admin.setEmail(email);
        admin.setFullName("Administrator");
        admin.setRole(Role.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);
        admin.setPasswordHash(encoder.encode(password));
        Long id = users.save(admin).getId();
        audit.record(id, "ACCOUNT_FIRST_ADMINISTRATOR", "User", id);
        log.info("Created the first administrator from SLOTSPACE_ADMIN_EMAIL. Sign in, change the password, and "
                + "remove SLOTSPACE_ADMIN_PASSWORD.");
    }
}
