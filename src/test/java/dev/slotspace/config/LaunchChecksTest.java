package dev.slotspace.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class LaunchChecksTest {

    private final MockEnvironment good = new MockEnvironment()
            .withProperty("spring.datasource.password", "k3-long-and-made-up")
            .withProperty("slotspace.seed.enabled", "false")
            .withProperty("server.servlet.session.cookie.secure", "true")
            .withProperty("slotspace.account.public-url", "https://slotspace.example");

    @Test
    void aProperSetUpStarts() {
        assertThat(LaunchChecks.problems(good)).isEmpty();
    }

    @Test
    void nothingSetIsNotSafe() {
        assertThat(LaunchChecks.problems(new MockEnvironment())).hasSize(4);
    }

    @ParameterizedTest
    @CsvSource({"spring.datasource.password,slotspace_dev", "spring.datasource.password,''", "slotspace.seed.enabled,true",
            "slotspace.account.show-reset-link,true", "server.servlet.session.cookie.secure,false",
            "slotspace.account.public-url,http://slotspace.example", "slotspace.account.public-url,https://localhost",
            "slotspace.account.public-url,not an address"})
    void eachUnsafeSettingIsRefused(String name, String value) {
        good.setProperty(name, value);
        assertThat(LaunchChecks.problems(good)).hasSize(1);
    }

    @Test
    void whatIsMissingButNotDangerousIsOnlySaid() {
        assertThat(LaunchChecks.warnings(good)).hasSize(3);
    }
}
