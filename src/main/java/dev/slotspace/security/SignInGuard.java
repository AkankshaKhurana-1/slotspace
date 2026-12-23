package dev.slotspace.security;

import dev.slotspace.repository.UserRepository;
import dev.slotspace.security.Attempts.Answer;
import dev.slotspace.security.Attempts.Rule;
import dev.slotspace.service.AuditService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/** Stops a sign-in before the password is looked at, once there have been too many wrong ones. */
@Component
public class SignInGuard extends OncePerRequestFilter {

    private final Attempts attempts;
    private final UserRepository users;
    private final AuditService audit;

    public SignInGuard(Attempts attempts, UserRepository users, AuditService audit) {
        this.attempts = attempts;
        this.users = users;
        this.audit = audit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equals(request.getMethod()) || !"/login".equals(Place.path(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String email = email(request.getParameter("email"));
        String place = Place.of(request);

        Answer pair = attempts.take(Rule.SIGN_IN, email + " " + place);
        Answer here = pair.allowed() ? attempts.take(Rule.SIGN_IN_PLACE, place) : pair;
        // Somebody guessing from many places must not be able to lock the owner out of their own office.
        Answer account = here.allowed() && !users.hasSignedInFrom(email, request.getRemoteAddr())
                ? attempts.take(Rule.SIGN_IN_ACCOUNT, email) : here;
        if (account.allowed()) {
            chain.doFilter(request, response);
            return;
        }
        if (account.first()) {
            // The address typed may be a mistake or nobody's, so it is noted as text and tied to no account.
            audit.record(null, "LOGIN_BLOCKED", null, null,
                    Map.of("email", email.substring(0, Math.min(email.length(), 200))), request.getRemoteAddr());
        }
        response.setHeader("Retry-After", String.valueOf(account.left().toSeconds()));
        response.sendRedirect(request.getContextPath() + "/login?wait=" + account.minutes());
    }

    /**
     * Sends a refused sign-in back to the form. A suspended person who typed the
     * right password was not guessing, so it is not held against them later.
     */
    public AuthenticationFailureHandler refused() {
        SimpleUrlAuthenticationFailureHandler back = new SimpleUrlAuthenticationFailureHandler("/login?error");
        return (request, response, why) -> {
            if (why instanceof AccountStatusException) {
                succeeded(request, request.getParameter("email"));
            }
            back.onAuthenticationFailure(request, response, why);
        };
    }

    void succeeded(HttpServletRequest request, String email) {
        String place = Place.of(request);
        attempts.clear(Rule.SIGN_IN, email(email) + " " + place);
        attempts.giveBack(Rule.SIGN_IN_PLACE, place);
        attempts.giveBack(Rule.SIGN_IN_ACCOUNT, email(email));
    }

    private static String email(String raw) {
        return raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
    }
}
