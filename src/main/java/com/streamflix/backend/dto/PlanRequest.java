package com.streamflix.backend.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class PlanRequest {

    @NotBlank(message = "El nombre del plan es obligatorio")
    @Size(max = 60)
    private String name;

    @NotNull(message = "El precio es obligatorio")
    @DecimalMin(value = "0.0", message = "El precio no puede ser negativo")
    private BigDecimal price;

    @NotNull(message = "La duración es obligatoria")
    @Min(value = 1, message = "La duración debe ser al menos 1 día")
    private Integer durationInDays;

    @NotNull(message = "El máximo de perfiles es obligatorio")
    @Min(value = 1, message = "Debe permitirse al menos 1 perfil")
    private Integer maxProfiles;

    /** Una característica por línea. */
    private String features;
}
