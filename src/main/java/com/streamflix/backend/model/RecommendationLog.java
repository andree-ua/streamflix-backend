package com.streamflix.backend.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Log de recomendaciones POR PERFIL.
 *
 * Cada perfil tiene gustos distintos aunque compartan cuenta, así que el motor
 * registra y consulta los logs con profile_id.
 */
@Entity
@Table(
    name = "recommendations_log",
    indexes = {
        @Index(name = "idx_recommendations_profile", columnList = "profile_id")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RecommendationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "profile_id")
    private Profile profile;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "movie_id", nullable = false)
    private Movie movie;

    @Column(precision = 5, scale = 4)
    private BigDecimal score;

    @Column(name = "algorithm_used", length = 100)
    private String algorithmUsed;

    @Column(columnDefinition = "TEXT")
    private String reason;

    @CreationTimestamp
    @Column(nullable = false, updatable = false, name = "created_at")
    private LocalDateTime createdAt;
}
