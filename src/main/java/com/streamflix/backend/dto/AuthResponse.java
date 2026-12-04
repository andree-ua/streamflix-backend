package com.streamflix.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Datos públicos de la cuenta devueltos por register/login/me.
 * Los JWT no se incluyen: viajan en cookies HttpOnly.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthResponse {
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
}
