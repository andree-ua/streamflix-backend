package com.streamflix.backend.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Historial de reproducción POR PERFIL.
 *
 * Una cuenta puede tener varios perfiles y cada uno conserva su propio
 * historial: por eso la clave foránea es profile_id, no user_id.
 */
@Entity
@Table(
    name = "watch_history",
    indexes = {
        @Index(name = "idx_watch_history_profile", columnList = "profile_id"),
        @Index(name = "idx_watch_history_profile_movie", columnList = "profile_id,movie_id")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WatchHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "profile_id")
    private Profile profile;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "movie_id", nullable = false)
    private Movie movie;

    @Column(name = "watched_seconds")
    @Builder.Default
    private Integer watchedSeconds = 0;

    @Column(nullable = false)
    @Builder.Default
    private Boolean completed = false;

    @Column(name = "last_watched_at")
    private LocalDateTime lastWatchedAt;
}
