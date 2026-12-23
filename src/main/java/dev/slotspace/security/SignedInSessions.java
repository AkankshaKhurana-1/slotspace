package dev.slotspace.security;

import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Where someone is signed in. Held in this server's memory, so with more than one
 * server it would need a shared session store.
 */
@Component
public class SignedInSessions {

    private final SessionRegistry registry;

    public SignedInSessions(SessionRegistry registry) {
        this.registry = registry;
    }

    /** @return how many other places the account is signed in */
    public int elsewhere(Long userId, String thisSession) {
        return others(userId, thisSession).size();
    }

    /**
     * Ends them at their next request.
     *
     * @param keep the session to leave alone, or null to end every one
     */
    public int signOut(Long userId, String keep) {
        List<SessionInformation> ending = others(userId, keep);
        ending.forEach(SessionInformation::expireNow);
        return ending.size();
    }

    private List<SessionInformation> others(Long userId, String keep) {
        return registry.getAllPrincipals().stream()
                .filter(p -> p instanceof AppUser u && u.getId().equals(userId))
                .flatMap(p -> registry.getAllSessions(p, false).stream())
                .filter(s -> !s.getSessionId().equals(keep)).toList();
    }
}
