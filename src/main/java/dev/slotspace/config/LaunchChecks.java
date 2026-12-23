package dev.slotspace.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The production profile will not start with settings that are only safe on a
 * developer's machine. Everything wrong is listed at once.
 */
@Configuration
@Profile("prod")
public class LaunchChecks {

    private static final Logger log = LoggerFactory.getLogger(LaunchChecks.class);
    private static final Set<String> KNOWN = Set.of("", "slotspace_dev", "change-me", "changeme", "password", "postgres", "slotspace");

    /** Runs before anything connects to the database. */
    @Bean
    static Settings launchSettings() {
        return new Settings();
    }

    static class Settings implements BeanFactoryPostProcessor, EnvironmentAware {
        private Environment env;

        @Override
        public void setEnvironment(Environment environment) {
            this.env = environment;
        }

        @Override
        public void postProcessBeanFactory(ConfigurableListableBeanFactory factory) {
            List<String> wrong = problems(env);
            if (!wrong.isEmpty()) {
                throw new IllegalStateException("Not safe to run in production:\n - " + String.join("\n - ", wrong));
            }
            warnings(env).forEach(log::warn);
        }
    }

    static List<String> problems(Environment env) {
        List<String> wrong = new ArrayList<>();
        if (KNOWN.contains(env.getProperty("spring.datasource.password", ""))) {
            wrong.add("SLOTSPACE_DB_PASSWORD is empty or a password anyone could guess.");
        }
        if (env.getProperty("slotspace.seed.enabled", Boolean.class, true)) {
            wrong.add("SLOTSPACE_SEED_ENABLED must be false: demonstration accounts have a published password.");
        }
        if (env.getProperty("slotspace.account.show-reset-link", Boolean.class, false)) {
            wrong.add("SLOTSPACE_SHOW_RESET_LINK must be false: it lets anyone open any account.");
        }
        if (!env.getProperty("server.servlet.session.cookie.secure", Boolean.class, false)) {
            wrong.add("SLOTSPACE_COOKIE_SECURE must be true, so sign-ins are never sent unencrypted.");
        }
        String url = env.getProperty("slotspace.account.public-url", "");
        if (!isPublicHttps(url)) {
            wrong.add("SLOTSPACE_PUBLIC_URL must be the https:// address people use. Links in emails start with it.");
        }
        return wrong;
    }

    static List<String> warnings(Environment env) {
        List<String> say = new ArrayList<>();
        if (env.getProperty("spring.mail.host", "").isBlank()) {
            say.add("No SLOTSPACE_MAIL_HOST: password reset links cannot be delivered and are written to this log.");
        }
        if ("local".equals(env.getProperty("slotspace.storage.provider", "local"))) {
            say.add("Files are kept on this machine's disk. Back it up, or set SLOTSPACE_STORAGE_PROVIDER=s3.");
        }
        if (!env.getProperty("slotspace.payment.razorpay.enabled", Boolean.class, false)) {
            say.add("Payments are off, so no booking can be confirmed.");
        } else if (env.getProperty("slotspace.payment.razorpay.test-mode", Boolean.class, true)) {
            say.add("Payments are in test mode: no real money is collected.");
        }
        if (env.getProperty("slotspace.ai.enabled", Boolean.class, false)
                && "not-configured".equals(env.getProperty("spring.ai.openai.api-key"))) {
            say.add("SLOTSPACE_AI_ENABLED is true but there is no SLOTSPACE_AI_API_KEY: the local rules answer instead.");
        }
        return say;
    }

    private static boolean isPublicHttps(String url) {
        try {
            URI u = URI.create(url);
            return "https".equals(u.getScheme()) && u.getHost() != null && !u.getHost().equals("localhost")
                    && !u.getHost().startsWith("127.");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Runs once the tables exist and before the first request is answered. */
    @Bean
    SmartInitializingSingleton noDemonstrationAccounts(JdbcTemplate jdbc) {
        return () -> {
            Integer found = jdbc.queryForObject("SELECT count(*) FROM users WHERE status = 'ACTIVE' AND email IN ("
                    + "'admin@slotspace.dev', 'owner.ludhiana@slotspace.dev', 'owner.pune@slotspace.dev', "
                    + "'owner.chennai@slotspace.dev', 'customer@slotspace.dev', 'buyer@slotspace.dev')", Integer.class);
            if (found != null && found > 0) {
                throw new IllegalStateException("This database holds " + found + " demonstration accounts whose password "
                        + "is published. Start production with an empty database.");
            }
        };
    }
}
