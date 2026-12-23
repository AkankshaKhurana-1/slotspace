package dev.slotspace.config;

import dev.slotspace.security.AppUser;
import dev.slotspace.security.AppUserDetailsService;
import dev.slotspace.security.LoginSuccessHandler;
import dev.slotspace.security.SignInGuard;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

/**
 * Authorisation is enforced here and again with @PreAuthorize on services.
 * Hiding a link in a template is never the control.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    /** Places one person can be signed in at once; one more ends the oldest. */
    private static final int MOST_SESSIONS = 5;

    private static final String[] PUBLIC_PAGES = {
            "/", "/about", "/how-it-works", "/compare", "/explore", "/explore/**",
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
    public SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    /** Tells the registry when a session ends or changes its id. */
    @Bean
    public HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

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
        // By default a suspended account is refused before its password is looked at,
        // which tells anyone who types the address. Only its owner should learn that.
        provider.setPreAuthenticationChecks(user -> { });
        provider.setPostAuthenticationChecks(user -> {
            if (!user.isAccountNonLocked()) {
                throw new LockedException(String.valueOf(((AppUser) user).getStatusNote()));
            }
            if (!user.isEnabled()) {
                throw new DisabledException("This account is not active");
            }
        });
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
    public SecurityFilterChain apiChain(HttpSecurity http, SessionRegistry sessions) throws Exception {
        http
            .securityMatcher("/api/**")
            .csrf(csrf -> csrf
                    .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                    .ignoringRequestMatchers(
                            new AntPathRequestMatcher("/api/public/**", HttpMethod.GET.name()),
                            new AntPathRequestMatcher("/api/payments/webhook/**")))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                    .maximumSessions(MOST_SESSIONS).sessionRegistry(sessions)
                    .expiredSessionStrategy(e -> e.getResponse().sendError(401, "Signed out")))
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

    /** The guard belongs inside the chain above, once, not in front of every request as well. */
    @Bean
    public FilterRegistrationBean<SignInGuard> guardOnlyInChain(SignInGuard guard) {
        FilterRegistrationBean<SignInGuard> bean = new FilterRegistrationBean<>(guard);
        bean.setEnabled(false);
        return bean;
    }

    @Bean
    @org.springframework.core.annotation.Order(2)
    public SecurityFilterChain webChain(HttpSecurity http,
                                        LoginSuccessHandler successHandler, SignInGuard guard,
                                        SessionRegistry sessions) throws Exception {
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
            .addFilterBefore(guard, UsernamePasswordAuthenticationFilter.class)
            .formLogin(form -> form
                    .loginPage("/login")
                    .loginProcessingUrl("/login")
                    .usernameParameter("email")
                    .passwordParameter("password")
                    .successHandler(successHandler)
                    .failureHandler(guard.refused())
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
                    .maximumSessions(MOST_SESSIONS).sessionRegistry(sessions).expiredUrl("/login?ended"))
            .exceptionHandling(e -> e.accessDeniedPage("/error/403"))
            .headers(headers -> headers
                    .frameOptions(frame -> frame.sameOrigin())
                    .contentSecurityPolicy(csp -> csp.policyDirectives(
                            "default-src 'self'; "
                            + "img-src 'self' data: blob: https://*.razorpay.com https://*.tile.openstreetmap.org; "
                            + "script-src 'self' https://checkout.razorpay.com; "
                            // Templates use style attributes for one-off layout; scripts are all
                            // external, so script-src needs no 'unsafe-inline'.
                            + "style-src 'self' 'unsafe-inline'; "
                            + "font-src 'self' data:; "
                            + "connect-src 'self' https://*.razorpay.com; "
                            + "frame-src https://*.razorpay.com; "
                            + "object-src 'none'; base-uri 'self'")));
        return http.build();
    }
}
