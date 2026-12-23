package dev.slotspace.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "goods_categories")
public class GoodsCategory extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String code;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(length = 512)
    private String description;

    @Column(nullable = false)
    private boolean hazardous = false;

    @Column(name = "requires_temperature_control", nullable = false)
    private boolean requiresTemperatureControl = false;

    @Column(name = "requires_humidity_control", nullable = false)
    private boolean requiresHumidityControl = false;

    @Column(nullable = false)
    private boolean active = true;
}
