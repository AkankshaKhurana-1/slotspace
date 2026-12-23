package dev.slotspace.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BlankMeansUnsetTest {

    @Test
    void anEmptyLineLeavesTheDefault() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().replace("systemEnvironment", new SystemEnvironmentPropertySource("systemEnvironment",
                Map.of("SLOTSPACE_AI_API_KEY", " ", "SLOTSPACE_MAIL_HOST", "mail.example", "OTHER", "")));
        env.getPropertySources().addLast(new MapPropertySource("file", Map.of("S3_BUCKET", "", "S3_REGION", "ap-south-1")));

        new BlankMeansUnset().postProcessEnvironment(env, null);

        assertThat(env.resolvePlaceholders("${SLOTSPACE_AI_API_KEY:none} ${SLOTSPACE_MAIL_HOST:none} ${S3_BUCKET:none} ${S3_REGION:none}"))
                .isEqualTo("none mail.example none ap-south-1");
        assertThat(env.getProperty("OTHER")).isEmpty();   // somebody else's setting is not touched
    }
}
