package dev.slotspace.payment;

import dev.slotspace.config.SlotSpaceProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/** Real money must be impossible to switch on by accident. */
class PaymentSettingsTest {

    @Configuration
    @EnableConfigurationProperties(SlotSpaceProperties.class)
    static class Config {}

    @ParameterizedTest
    @CsvSource({
            "false, '',            '',  true,  true",    // switched off: nothing to check
            "true,  rzp_test_a,    s,   true,  true",
            "true,  rzp_live_a,    s,   false, true",
            "true,  rzp_live_a,    s,   true,  false",   // a live key while in test mode
            "true,  rzp_test_a,    s,   false, false",
            "true,  rzp_test_a,    '',  true,  false",
            "true,  '',            s,   true,  false"})
    @DisplayName("half a configuration, or a live key in test mode, stops startup")
    void startup(boolean enabled, String key, String secret, boolean test, boolean starts) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
                .withUserConfiguration(Config.class)
                .withPropertyValues("slotspace.payment.razorpay.enabled=" + enabled,
                        "slotspace.payment.razorpay.key-id=" + key,
                        "slotspace.payment.razorpay.key-secret=" + secret,
                        "slotspace.payment.razorpay.test-mode=" + test)
                .run(c -> assertThat(c.getStartupFailure() == null).isEqualTo(starts));
    }
}
