package com.streamflix.backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Registro / solicitud de suscripción.
 *
 * El usuario deja sus datos y el voucher de Yape/Plin. La cuenta queda en
 * PENDING hasta que un Admin la apruebe y le entregue una contraseña temporal.
 */
@Data
public class RegisterRequest {

    @NotBlank(message = "El nombre es obligatorio")
    @Size(max = 100)
    private String name;

    @NotBlank(message = "El email es obligatorio")
    @Email(message = "Email inválido")
    @Size(max = 150)
    private String email;

    /** WhatsApp del cliente (se muestra al Admin en Pagos pendientes). */
    @Size(max = 30)
    private String phoneNumber;

    @Size(max = 20)
    private String paymentMethod;

    /** Voucher codificado como data URL (image/*). */
    private String voucherUrl;

    /** Plan elegido por id (nuevo contrato). */
    private Long planId;

    /** Compatibilidad con el contrato anterior por código (BASIC/STANDARD/PREMIUM). */
    @Size(max = 50)
    private String plan;
}
