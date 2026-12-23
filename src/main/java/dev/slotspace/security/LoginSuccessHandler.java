package dev.slotspace.security;

import dev.slotspace.domain.User;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.service.AuditService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Instant;

/** Records the login, then sends each role to its own dashboard. */
@Component
public class LoginSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    private final UserRepository users;
    private final AuditService audit;

    public LoginSuccessHandler(UserRepository users, AuditService audit) {
        this.users = users;
        this.audit = audit;
        setTargetUrlParameter("redirectTo");
    }

    @Override
    @Transactional
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication)
            throws IOException, ServletException {

        if (authentication.getPrincipal() instanceof AppUser principal) {
            User user = users.findById(principal.getId()).orElse(null);
            if (user == null || !user.isActive()) {
                // Suspended while the password was being checked. The session is already
                // registered here, so either this or the suspension ends it.
                request.getSession().invalidate();
                SecurityContextHolder.clearContext();
                getRedirectStrategy().sendRedirect(request, response, "/login?ended");
                return;
            }
            user.setLastLoginAt(Instant.now());
            users.save(user);
            audit.record(principal.getId(), "LOGIN", "User", principal.getId(),
                    null, request.getRemoteAddr());

            if (request.getSession(false) == null
                    || request.getSession().getAttribute("SPRING_SECURITY_SAVED_REQUEST") == null) {
                setDefaultTargetUrl(switch (principal.getRole()) {
                    case ADMIN -> "/admin";
                    case OWNER -> "/owner";
                    case CUSTOMER -> "/dashboard";
                });
            }
        }
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
