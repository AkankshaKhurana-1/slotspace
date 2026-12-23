package dev.slotspace.dto.request;

import dev.slotspace.domain.enums.Role;
import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RegistrationForm {

    @NotBlank(message = "Tell us your name")
    @Size(max = 160)
    private String fullName;

    @NotBlank(message = "An email address is needed")
    @Email(message = "That does not look like an email address")
    @Size(max = 190)
    private String email;

    @Pattern(regexp = "^$|^[+0-9 ()-]{7,20}$", message = "Use digits, spaces and + ( ) - only")
    private String phone;

    @NotBlank(message = "Choose a password")
    @Size(min = 10, max = 128, message = "Use at least 10 characters")
    private String password;

    @NotBlank(message = "Repeat the password")
    private String confirmPassword;

    @NotNull(message = "Choose whether you are booking or listing space")
    private Role role = Role.CUSTOMER;

    /** Only read when role is OWNER. */
    @Size(max = 190)
    private String companyName;

    @AssertTrue(message = "You need to accept the terms to continue")
    private boolean acceptTerms;

    public boolean passwordsMatch() {
        return password != null && password.equals(confirmPassword);
    }

    public boolean isOwner() {
        return role == Role.OWNER;
    }
}
