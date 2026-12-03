package com.streamflix.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Datos publicos del usuario devueltos por register/login.
 * Los JWT no se incluyen aqui: viajan en cookies HttpOnly.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthResponse {
    private Long id;
    private String name;
    private String email;
    private String plan;
    private String role;
    private String status;
}
