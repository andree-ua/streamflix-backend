package com.streamflix.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Respuesta de aprobación: la contraseña temporal se muestra UNA sola vez en
 * el panel del Admin para que pueda entregársela al cliente.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApproveUserResponse {
    private AdminUserResponse user;
    private String temporaryPassword;
    private String message;
}
