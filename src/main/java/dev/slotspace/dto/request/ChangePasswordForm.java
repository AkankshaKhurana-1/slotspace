package dev.slotspace.dto.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ChangePasswordForm {

    @NotBlank(message = "Enter your current password")
    private String current;

    @NotBlank(message = "Choose a new password")
    @NewPassword
    private String password;

    @NotBlank(message = "Repeat the new password")
    private String confirmPassword;

    public boolean passwordsMatch() {
        return password != null && password.equals(confirmPassword);
    }
}
