package com.streamflix.backend.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Vista administrativa de una cuenta. El voucher NO viaja en el listado
 * general: es una imagen Base64 muy pesada y su descarga masiva tumbaba el
 * panel. Se consulta bajo demanda en GET /api/admin/users/{id}/voucher.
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

    @JsonIgnore
    private String voucherUrl;

    private LocalDateTime createdAt;
}
