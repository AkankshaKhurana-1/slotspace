package dev.slotspace.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ResetPasswordForm {

    @NotBlank
    private String token;

    @NotBlank(message = "Choose a password")
    @Size(min = 10, max = 128, message = "Use at least 10 characters")
    private String password;

    @NotBlank(message = "Repeat the password")
    private String confirmPassword;

    public boolean passwordsMatch() {
        return password != null && password.equals(confirmPassword);
    }
}
