package com.streamflix.backend.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Calificación enviada por el perfil activo desde el frontend.
 * El score usa la misma escala que el motor de IA: 1.0 a 5.0.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RatingRequest {

    @NotNull(message = "El profileId es obligatorio")
    private Long profileId;

    @NotNull(message = "El score es obligatorio")
    @DecimalMin(value = "1.0", message = "El score mínimo es 1.0")
    @DecimalMax(value = "5.0", message = "El score máximo es 5.0")
    private BigDecimal score;
}
