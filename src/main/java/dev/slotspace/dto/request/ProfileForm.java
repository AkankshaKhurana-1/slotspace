package dev.slotspace.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.Locale;

/** What someone may change about their own account. The last three are read for owners only. */
@Getter
@Setter
public class ProfileForm {

    @NotBlank(message = "Your name is needed")
    @Size(max = 160, message = "Use 160 characters or fewer")
    private String fullName;

    @Pattern(regexp = "^$|^[+0-9 ()-]{7,20}$", message = "Use digits, spaces and + ( ) - only")
    private String phone;

    @Size(max = 190, message = "Use 190 characters or fewer")
    private String companyName;

    /** State code, PAN, entity number, Z, check character. The format only: nobody is asked whether it exists. */
    @Pattern(regexp = "^$|^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$",
            message = "A GST number has 15 characters, like 27ABCDE1234F1Z5")
    private String gstNumber;

    @Size(max = 512, message = "Use 512 characters or fewer")
    private String contactAddress;

    public void setGstNumber(String value) {
        this.gstNumber = value == null ? null : value.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
    }
}
