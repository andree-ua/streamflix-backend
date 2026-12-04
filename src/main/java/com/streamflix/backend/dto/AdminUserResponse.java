package com.streamflix.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Vista administrativa de una cuenta. Incluye el voucher y el WhatsApp para
 * la pestaña "Pagos pendientes" del AdminDashboard.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminUserResponse {
    private Long id;
    private String name;
    private String email;
    private String phoneNumber;
    private Long planId;
    private String plan;
    private Integer maxProfiles;
    private String role;
    private String status;
    private Boolean requiresPasswordChange;
    private LocalDateTime expirationDate;
    private String paymentMethod;
    private String voucherUrl;
    private LocalDateTime createdAt;
}
