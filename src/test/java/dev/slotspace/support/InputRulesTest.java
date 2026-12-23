package dev.slotspace.support;

import dev.slotspace.dto.request.ChangePasswordForm;
import dev.slotspace.dto.request.ProfileForm;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Rules for what people type")
class InputRulesTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @ParameterizedTest
    @ValueSource(strings = {"//evil.test", "https://evil.test", "/\\evil.test", "/a\r\nX: y", "", "saved"})
    void aRedirectNeverLeavesTheSite(String path) {
        assertThat(LocalPath.or(path, "/saved")).isEqualTo("/saved");
    }

    @Test
    void aLocalPathIsKept() {
        assertThat(LocalPath.or("/compare?w=a&w=b", "/saved")).isEqualTo("/compare?w=a&w=b");
        assertThat(LocalPath.or(null, "/saved")).isEqualTo("/saved");
    }

    @Test
    void everyPasswordAcceptedCanBeStored() {
        assertThat(problems("123456789")).isEqualTo(1);
        assertThat(problems("1234567890")).isZero();
        assertThat(problems("x".repeat(72))).isZero();
        new BCryptPasswordEncoder(4).encode("x".repeat(72));
        assertThat(problems("x".repeat(73))).isEqualTo(1);
        assertThat(problems("गोदाम".repeat(5))).as("25 letters, 75 bytes").isEqualTo(1);
    }

    @Test
    void aGstNumberIsTidiedThenItsFormatChecked() {
        ProfileForm f = new ProfileForm();
        f.setFullName("A");
        f.setGstNumber(" 27aafcd5678k1z2 ");
        assertThat(f.getGstNumber()).isEqualTo("27AAFCD5678K1Z2");
        assertThat(validator.validate(f)).isEmpty();
        f.setGstNumber("27AAFCD5678K1");
        assertThat(validator.validate(f)).hasSize(1);
    }

    private int problems(String password) {
        ChangePasswordForm f = new ChangePasswordForm();
        f.setCurrent("x");
        f.setPassword(password);
        f.setConfirmPassword(password);
        return validator.validate(f).size();
    }
}
