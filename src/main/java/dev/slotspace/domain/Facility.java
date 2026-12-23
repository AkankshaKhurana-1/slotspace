package dev.slotspace.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "facilities")
public class Facility extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String code;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(length = 64)
    private String icon;

    /** Grouping shown in filter panels: SECURITY, HANDLING, UTILITIES, CLIMATE, GENERAL. */
    @Column(nullable = false, length = 64)
    private String grouping = "GENERAL";

    @Column(name = "security_related", nullable = false)
    private boolean securityRelated = false;

    @Column(nullable = false)
    private boolean active = true;
}
