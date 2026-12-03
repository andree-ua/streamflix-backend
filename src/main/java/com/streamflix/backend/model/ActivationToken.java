package com.streamflix.backend.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Token de activacion de un solo uso.
 *
 * Se genera cuando un ADMIN aprueba a un usuario PENDING. El usuario recibe
 * el UUID por correo y lo canjea en POST /api/auth/setup-password.
 * Expira a las 24 horas y queda marcado como "used" al canjearse.
 */
@Entity
@Table(
    name = "activation_tokens",
    indexes = {
        @Index(name = "idx_activation_tokens_token", columnList = "token", unique = true)
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ActivationToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** UUID almacenado como CHAR(36) para que sea legible y facil de indexar. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 36)
    private UUID token;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(name = "expiry_date", nullable = false)
    private LocalDateTime expiryDate;

    @Column(nullable = false)
    @Builder.Default
    private boolean used = false;
}
