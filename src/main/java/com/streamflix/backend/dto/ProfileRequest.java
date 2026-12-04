package com.streamflix.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ProfileRequest {

    @NotBlank(message = "El nombre del perfil es obligatorio")
    @Size(max = 40, message = "El nombre no puede superar 40 caracteres")
    private String name;

    @Size(max = 1000)
    private String avatarUrl;

    /**
     * PIN de 4 dígitos.
     * null = no tocar el PIN actual (en updates) / sin PIN (en creación).
     * ""   = eliminar el PIN (solo en updates).
     */
    private String pin;

    private Boolean isKids;
}
