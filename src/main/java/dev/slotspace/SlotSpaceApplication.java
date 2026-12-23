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
        SpringApplication.run(SlotSpaceApplication.class, args);
    }
}
