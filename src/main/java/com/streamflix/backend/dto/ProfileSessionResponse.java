package com.streamflix.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Resultado de validar un PIN: token temporal de perfil + datos del perfil.
 * El token también se entrega como cookie HttpOnly para el navegador.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProfileSessionResponse {
    private String token;
    private ProfileDto profile;
}
