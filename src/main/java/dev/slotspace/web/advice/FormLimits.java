package dev.slotspace.web.advice;

import dev.slotspace.security.Attempts;
import dev.slotspace.security.Attempts.Answer;
import dev.slotspace.security.Attempts.Rule;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.security.Place;
import dev.slotspace.support.TooManyAttemptsException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Map;

/** Keeps the forms anyone can send, and the ones that cost money, from being flooded. */
@Configuration
public class FormLimits implements WebMvcConfigurer, HandlerInterceptor {

    private static final Map<String, Rule> FORMS = Map.of(
            "/register", Rule.REGISTER,
            "/forgot-password", Rule.FORGOT,
            "/reset-password", Rule.RESET,
            "/contact", Rule.CONTACT,
            "/ai-matchmaker", Rule.AI,
            "/ai-matchmaker/refine", Rule.AI,
            "/assistant", Rule.AI);

    private final Attempts attempts;

    public FormLimits(Attempts attempts) {
        this.attempts = attempts;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(FORMS.keySet().toArray(String[]::new))
                .addPathPatterns("/api/public/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = Place.path(request);
        Rule rule = path.startsWith("/api/public/") ? Rule.PUBLIC_API
                : "POST".equals(request.getMethod()) ? FORMS.get(path) : null;
        if (rule == null) {
            return true;
        }
        String who = CurrentUser.id().map(id -> "user " + id).orElseGet(() -> Place.of(request));
        Answer answer = attempts.take(rule, who);
        if (!answer.allowed()) {
            response.setHeader("Retry-After", String.valueOf(answer.left().toSeconds()));
            throw new TooManyAttemptsException("That was sent too many times.", answer.minutes());
        }
        return true;
    }
}
