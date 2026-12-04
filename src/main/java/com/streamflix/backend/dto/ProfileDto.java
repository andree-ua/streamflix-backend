package com.streamflix.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Perfil tal como lo consume el frontend. Nunca incluye el hash del PIN.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProfileDto {
    private Long id;
    private String name;
    private String avatarUrl;
    private Boolean isKids;
    private Boolean hasPin;
    private LocalDateTime createdAt;
}
