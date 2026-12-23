package dev.slotspace;

import dev.slotspace.config.SlotSpaceProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableConfigurationProperties(SlotSpaceProperties.class)
@EnableJpaAuditing
@EnableScheduling
@EnableAsync
public class SlotSpaceApplication {
    public static void main(String[] args) {
        // Listings, stays and deadlines are all in India, so "today" and every time
        // shown are Indian wherever the server runs. The database keeps UTC.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Kolkata"));
        SpringApplication.run(SlotSpaceApplication.class, args);
    }
}
