package dev.slotspace.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A copied .env has lines such as "SLOTSPACE_AI_API_KEY=" for what is not used.
 * Those are taken as not set, so the default applies, instead of as an empty
 * value that stops the application or switches something off by accident.
 */
public class BlankMeansUnset implements EnvironmentPostProcessor, Ordered {

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;   // after the files have been read
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        List<PropertySource<?>> all = new ArrayList<>();
        environment.getPropertySources().forEach(all::add);
        for (PropertySource<?> source : all) {
            if (!(source instanceof EnumerablePropertySource<?> settings)) {
                continue;
            }
            Map<String, Object> filled = new LinkedHashMap<>();
            boolean blank = false;
            for (String name : settings.getPropertyNames()) {
                Object value = settings.getProperty(name);
                if ((name.startsWith("SLOTSPACE_") || name.startsWith("S3_")) && String.valueOf(value).isBlank()) {
                    blank = true;
                } else {
                    filled.put(name, value);
                }
            }
            if (blank) {
                environment.getPropertySources().replace(source.getName(), "systemEnvironment".equals(source.getName())
                        ? new org.springframework.core.env.SystemEnvironmentPropertySource(source.getName(), filled)
                        : new MapPropertySource(source.getName(), filled));
            }
        }
    }
}
