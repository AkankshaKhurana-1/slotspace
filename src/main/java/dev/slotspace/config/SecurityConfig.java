package dev.slotspace.config;

import dev.slotspace.security.AppUserDetailsService;
import dev.slotspace.security.LoginSuccessHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

/**
 * Authorisation is enforced here and again with @PreAuthorize on services.
 * Hiding a link in a template is never the control.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private static final String[] PUBLIC_PAGES = {
            "/", "/about", "/how-it-works", "/explore", "/explore/**",
            "/warehouses/*", "/warehouses/*/zones", "/ai-matchmaker", "/ai-matchmaker/**", "/pricing",
            "/contact", "/faq", "/privacy", "/terms",
            "/login", "/register", "/register/**", "/forgot-password", "/reset-password",
            "/css/**", "/js/**", "/img/**", "/media/**", "/fonts/**", "/vendor/**",
            "/favicon.ico", "/error", "/error/**", "/actuator/health"
    };

    private static final String[] PUBLIC_APIS = {
            "/api/public/**", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html"
    };

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider(AppUserDetailsService uds,
                                                            PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(uds);
        provider.setPasswordEncoder(encoder);
        provider.setHideUserNotFoundExceptions(true);
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration cfg)
            throws Exception {
        return cfg.getAuthenticationManager();
    }

    /** Stateless JSON API: token-less, same session cookie, but CSRF handled by the header. */
    @Bean
    @org.springframework.core.annotation.Order(1)
    public SecurityFilterChain apiChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher("/api/**")
            .csrf(csrf -> csrf
                    .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                    .ignoringRequestMatchers(
                            new AntPathRequestMatcher("/api/public/**", HttpMethod.GET.name()),
                            new AntPathRequestMatcher("/api/payments/webhook/**")))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers("/api/public/**").permitAll()
                    .requestMatchers("/api/payments/webhook/**").permitAll()
                    .requestMatchers("/api/admin/**").hasRole("ADMIN")
                    .requestMatchers("/api/owner/**").hasRole("OWNER")
                    .requestMatchers("/api/**").authenticated())
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .exceptionHandling(e -> e.authenticationEntryPoint(
                    (req, res, ex) -> res.sendError(401, "Authentication required")));
        return http.build();
    }

    @Bean
    @org.springframework.core.annotation.Order(2)
    public SecurityFilterChain webChain(HttpSecurity http,
                                        LoginSuccessHandler successHandler) throws Exception {
        http
            .csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()))
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers(PUBLIC_PAGES).permitAll()
                    .requestMatchers(PUBLIC_APIS).permitAll()
                    .requestMatchers("/admin/**").hasRole("ADMIN")
                    .requestMatchers("/owner/**").hasRole("OWNER")
                    // Owners work on the same booking pages as customers: each
                    // page shows only their own side, and every action is checked
                    // again in the service against the actor's relationship to it.
                    .requestMatchers("/bookings/**", "/notifications/**", "/profile/**")
                            .hasAnyRole("CUSTOMER", "OWNER", "ADMIN")
                    .requestMatchers("/dashboard/**", "/saved/**", "/saved",
                            "/assistant/**", "/payments/**").hasAnyRole("CUSTOMER", "ADMIN")
                    .anyRequest().authenticated())
            .formLogin(form -> form
                    .loginPage("/login")
                    .loginProcessingUrl("/login")
                    .usernameParameter("email")
                    .passwordParameter("password")
                    .successHandler(successHandler)
                    .failureUrl("/login?error")
                    .permitAll())
            .logout(logout -> logout
                    .logoutUrl("/logout")
                    .logoutSuccessUrl("/?loggedOut")
                    .deleteCookies("JSESSIONID")
                    .invalidateHttpSession(true)
                    .permitAll())
            .sessionManagement(s -> s
                    .sessionFixation(org.springframework.security.config.annotation.web.configurers
                            .SessionManagementConfigurer.SessionFixationConfigurer::newSession)
                    .maximumSessions(5))
            .exceptionHandling(e -> e.accessDeniedPage("/error/403"))
            .headers(headers -> headers
                    .frameOptions(frame -> frame.sameOrigin())
                    .contentSecurityPolicy(csp -> csp.policyDirectives(
                            "default-src 'self'; "
                            + "img-src 'self' data: blob: https://*.tile.openstreetmap.org; "
                            + "script-src 'self' https://checkout.razorpay.com; "
                            // Templates use style attributes for one-off layout; scripts are all
                            // external, so script-src needs no 'unsafe-inline'.
                            + "style-src 'self' 'unsafe-inline'; "
                            + "font-src 'self' data:; "
                            + "connect-src 'self' https://api.razorpay.com; "
                            + "frame-src https://api.razorpay.com https://checkout.razorpay.com; "
                            + "object-src 'none'; base-uri 'self'")));
        return http.build();
    }
}
