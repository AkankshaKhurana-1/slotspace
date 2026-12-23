package dev.slotspace.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** An administrator correcting somebody's sign-in address. */
@Getter
@Setter
public class ChangeEmailForm {

    @NotBlank(message = "Enter the new email address.")
    @Email(message = "That does not look like an email address.")
    @Size(max = 190, message = "That email address is too long.")
    private String email;

    /** The administrator's own, not the account's. */
    @NotBlank(message = "Enter your own password to confirm this.")
    private String password;

    /** Addresses are pasted, often with a space on the end. */
    public void setEmail(String email) {
        this.email = email == null ? null : email.trim();
    }
}
