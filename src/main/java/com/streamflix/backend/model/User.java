package com.streamflix.backend.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(
    name = "users",
    indexes = {
        @Index(name = "idx_users_email", columnList = "email", unique = true),
        @Index(name = "idx_users_status", columnList = "status")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank
    @Email
    @Size(max = 150)
    @Column(nullable = false, length = 150)
    private String email;

    // Null hasta que el usuario complete el flujo de setup-password (2B).
    @Column(name = "password_hash", nullable = true, length = 255)
    private String passwordHash;

    @NotBlank
    @Size(max = 100)
    @Column(nullable = false, length = 100)
    private String name;

    /** Plan contratado (relación con la tabla editable por el Admin). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id")
    private Plan plan;

    @Size(max = 30)
    @Column(name = "phone_number", length = 30)
    private String phoneNumber;

    /** Fecha y hora en que vence la membresía actual. */
    @Column(name = "expiration_date")
    private LocalDateTime expirationDate;

    /**
     * true cuando el Admin aprobó la cuenta con una contraseña temporal.
     * El frontend obliga a cambiarla antes de entrar al selector de perfiles.
     */
    @Column(name = "requires_password_change", nullable = false,
        columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean requiresPasswordChange = false;

    /** Método de pago declarado en el registro: YAPE o PLIN. */
    @Size(max = 20)
    @Column(name = "payment_method", length = 20)
    private String paymentMethod;

    /**
     * Voucher de pago (imagen Yape/Plin) codificado como data URL.
     * Se guarda en LONGTEXT para no depender del disco efímero de Render.
     */
    @Lob
    @Column(name = "voucher_url", columnDefinition = "LONGTEXT")
    private String voucherUrl;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, columnDefinition = "varchar(20) default 'CLIENTE'")
    @Builder.Default
    private Role role = Role.CLIENTE;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, columnDefinition = "varchar(30) default 'PENDING'")
    @Builder.Default
    private Status status = Status.PENDING;

    /*
     * Campos legacy utilizados por el motor de recomendaciones actual.
     * No forman parte del nuevo contrato de autenticación, pero se conservan
     * para no romper RecommendationService en esta sub-fase.
     */
    @Column
    private Integer age;

    @Column(length = 10)
    private String gender;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
