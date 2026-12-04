package com.streamflix.backend.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * Perfil de una cuenta (relación 1 User -> N Profile).
 *
 * El PIN es opcional y se almacena SIEMPRE como hash BCrypt. Nunca se expone
 * el hash en las respuestas: los DTOs solo publican `hasPin`.
 */
@Entity
@Table(
    name = "profiles",
    indexes = {
        @Index(name = "idx_profiles_user", columnList = "user_id")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Profile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @NotBlank
    @Size(max = 40)
    @Column(nullable = false, length = 40)
    private String name;

    @Size(max = 1000)
    @Column(name = "avatar_url", length = 1000)
    private String avatarUrl;

    /** Hash BCrypt del PIN de 4 dígitos. Null = perfil sin PIN. */
    @Column(name = "pin_hash", length = 255)
    private String pin;

    @Column(name = "is_kids", nullable = false, columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean isKids = false;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
