package com.streamflix.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TrailerDto {
    private Integer tmdbId;
    private String key;
    private String name;
    private String site;
    private boolean available;
}
