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
}
