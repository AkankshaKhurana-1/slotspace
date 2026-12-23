package dev.slotspace.security;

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
    private final SignInGuard guard;

    public LoginSuccessHandler(UserRepository users, AuditService audit, SignInGuard guard) {
        this.guard = guard;
        this.users = users;
        this.audit = audit;
    }

    @Override
    @Transactional
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication)
            throws IOException, ServletException {

        if (authentication.getPrincipal() instanceof AppUser principal) {
            guard.succeeded(request, principal.getUsername());
            // One statement that touches one column: it waits for a suspension in
            // progress, then sees it, and can never write an old status back.
            if (users.recordSignIn(principal.getId(), Instant.now()) == 0) {
                // The session is already registered here, so either this or the suspension ends it.
                request.getSession().invalidate();
                SecurityContextHolder.clearContext();
                getRedirectStrategy().sendRedirect(request, response, "/login?ended");
                return;
            }
            audit.record(principal.getId(), "LOGIN", "User", principal.getId(),
                    null, request.getRemoteAddr());
        }
        super.onAuthenticationSuccess(request, response, authentication);
    }

    /** This object is shared by everyone signing in, so the answer is worked out, never stored. */
    @Override
    protected String determineTargetUrl(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof AppUser user)) {
            return "/";
        }
        return switch (user.getRole()) {
            case ADMIN -> "/admin";
            case OWNER -> "/owner";
            case CUSTOMER -> "/dashboard";
        };
    }
}
