package dev.slotspace.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "owner_profiles")
public class OwnerProfile extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(name = "company_name", length = 190)
    private String companyName;

    @Column(name = "gst_number", length = 32)
    private String gstNumber;

    @Column(name = "contact_address", length = 512)
    private String contactAddress;

    /** Opaque reference to a payout arrangement. No bank details are stored. */
    @Column(name = "payout_reference", length = 128)
    private String payoutReference;

    @Column(nullable = false)
    private boolean verified = false;
}
