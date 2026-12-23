package dev.slotspace.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ApiDocs {

    @Bean
    public OpenAPI openApi() {
        return new OpenAPI().info(new Info().title("SlotSpace public API").version("1")
                .description("Live warehouse listings, the zones in them and whether a zone suits a stay. Everything else "
                        + "on the platform, such as booking and paying, is done on the site by someone signed in."));
    }
}
