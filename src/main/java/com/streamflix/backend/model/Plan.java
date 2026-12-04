package com.streamflix.backend.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Plan comercial de Lumière.
 *
 * El plan define el precio, la duración de la membresía y, sobre todo, el
 * número máximo de perfiles que puede crear una cuenta (relación 1 cuenta -> N
 * perfiles). El Admin puede editarlo en tiempo real desde /admin.
 */
@Entity
@Table(
    name = "plans",
    indexes = {
        @Index(name = "idx_plans_name", columnList = "name", unique = true)
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Plan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank
    @jakarta.validation.constraints.Size(max = 60)
    @Column(nullable = false, length = 60, unique = true)
    private String name;

    @NotNull
    @PositiveOrZero
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @NotNull
    @Positive
    @Column(name = "duration_in_days", nullable = false)
    private Integer durationInDays;

    @NotNull
    @Positive
    @Column(name = "max_profiles", nullable = false)
    private Integer maxProfiles;

    /**
     * Características del plan, una por línea.
     * Se guarda como texto para que el Admin pueda editarlas sin migraciones.
     */
    @Column(columnDefinition = "TEXT")
    private String features;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
