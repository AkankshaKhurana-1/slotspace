package dev.slotspace.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

public final class CurrentUser {

    private CurrentUser() {
    }

    public static Optional<AppUser> get() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()
                || !(auth.getPrincipal() instanceof AppUser user)) {
            return Optional.empty();
        }
        return Optional.of(user);
    }

    public static Optional<Long> id() {
        return get().map(AppUser::getId);
    }
}
