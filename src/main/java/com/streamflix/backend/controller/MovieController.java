package com.streamflix.backend.controller;

import com.streamflix.backend.dto.MovieDto;
import com.streamflix.backend.dto.TrailerDto;
import com.streamflix.backend.dto.VideoUrlRequest;
import com.streamflix.backend.service.MovieService;
import com.streamflix.backend.service.TrendingService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/movies")
public class MovieController {

    @Autowired
    private MovieService movieService;

    @Autowired
    private TrendingService trendingService;

    /**
     * Tendencias globales: SOLO películas que ya existen en nuestra BD y que
     * tienen video_url válida (las 90 descargadas). Nunca se devuelven fichas
     * que existan únicamente en TMDB.
     */
    @GetMapping("/trending")
    public ResponseEntity<List<MovieDto>> getTrending(
            @RequestParam(defaultValue = "24") int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        return ResponseEntity.ok(trendingService.getTrending(safeLimit));
    }

    @GetMapping
    public ResponseEntity<Page<MovieDto>> getAllMovies(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "id") String sortBy,
            @RequestParam(defaultValue = "asc") String direction) {

        Sort sort = direction.equalsIgnoreCase("desc") ? Sort.by(sortBy).descending() : Sort.by(sortBy).ascending();
        Pageable pageable = PageRequest.of(page, size, sort);
        return ResponseEntity.ok(movieService.getAllMovies(pageable));
    }

    /**
     * Tráiler oficial de YouTube (video_key) para el reproductor del modal.
     */
    @GetMapping("/{tmdbId}/trailer")
    public ResponseEntity<TrailerDto> getTrailer(@PathVariable Integer tmdbId) {
        return ResponseEntity.ok(movieService.getTrailer(tmdbId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<MovieDto> getMovieById(@PathVariable Long id) {
        return ResponseEntity.ok(movieService.getMovieById(id));
    }

    /**
     * Actualiza la URL del video completo (CDN externo) de una pelicula.
     * Body: { "videoUrl": "https://..." }
     */
    @PutMapping("/{id}/video")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<MovieDto> updateVideoUrl(
            @PathVariable Long id,
            @Valid @RequestBody VideoUrlRequest request) {

        MovieDto updated = movieService.updateVideoUrl(id, request.getVideoUrl());
        trendingService.invalidateCache();
        return ResponseEntity.ok(updated);
    }

    @GetMapping("/search")
    public ResponseEntity<Page<MovieDto>> searchMovies(
            @RequestParam("q") String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        Pageable pageable = PageRequest.of(page, size, Sort.by("voteAverage").descending());
        return ResponseEntity.ok(movieService.searchMovies(query, pageable));
    }
}
