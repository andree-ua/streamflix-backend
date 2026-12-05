package com.streamflix.backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MovieDto {
    private Long id;
    private Integer tmdbId;
    private String title;
    private String overview;
    private LocalDate releaseDate;
    private String posterPath;
    private String backdropPath;
    private Integer runtime;
    private BigDecimal voteAverage;
    private String trailerUrl;

    @JsonAlias("video_url")
    private String videoUrl;

    private Boolean isHidden;

    private List<String> genres;

    /**
     * Fuerza HTTPS en las URLs de video (Bunny.net) para evitar Mixed Content
     * cuando el frontend se sirve por HTTPS. Se normaliza en la respuesta para
     * cubrir también filas antiguas guardadas con http://.
     */
    public String getVideoUrl() {
        if (videoUrl == null) {
            return null;
        }
        String trimmed = videoUrl.trim();
        if (trimmed.regionMatches(true, 0, "http://", 0, 7)) {
            return "https://" + trimmed.substring(7);
        }
        return trimmed;
    }
}
