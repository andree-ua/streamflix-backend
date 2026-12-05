package com.streamflix.backend.service;

import com.streamflix.backend.dto.MovieDto;
import com.streamflix.backend.dto.TrailerDto;
import com.streamflix.backend.model.Genre;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.repository.MovieRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class MovieService {

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private TmdbService tmdbService;

    @Transactional(readOnly = true)
    public Page<MovieDto> getAllMovies(Pageable pageable) {
        // Solo titulos con video_url valida: el catalogo publico debe ser reproducible.
        return movieRepository.findAllWithValidVideo(pageable).map(this::mapToDto);
    }

    @Transactional(readOnly = true)
    public MovieDto getMovieById(Long id) {
        Movie movie = movieRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Película no encontrada con ID: " + id));

        // Soft delete: una pelicula oculta se comporta como inexistente en la API publica.
        if (movie.isHidden()) {
            throw new RuntimeException("Película no encontrada con ID: " + id);
        }
        return mapToDto(movie);
    }

    /**
     * Listado para el panel de administracion: solo peliculas reproducibles
     * (video_url valida). Incluye las ocultas para poder auditarlas.
     */
    @Transactional(readOnly = true)
    public List<MovieDto> getAllMoviesForAdmin() {
        return movieRepository.findAllWithValidVideoForAdmin()
                .stream()
                .map(this::mapToDto)
                .toList();
    }

    /**
     * Soft delete de una pelicula. No borra la fila ni sus relaciones.
     */
    @Transactional
    public MovieDto hideMovie(Long id) {
        Movie movie = movieRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Película no encontrada con ID: " + id));

        movie.setHidden(true);
        return mapToDto(movieRepository.save(movie));
    }

    /**
     * Guarda (o limpia) la URL del video completo alojado en un CDN externo.
     */
    @Transactional
    public MovieDto updateVideoUrl(Long id, String videoUrl) {
        Movie movie = movieRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Pelicula no encontrada con ID: " + id));

        String normalized = videoUrl == null ? null : videoUrl.trim();
        // Evita guardar nuevas URLs con Mixed Content (http:// en páginas https).
        if (normalized != null && normalized.regionMatches(true, 0, "http://", 0, 7)) {
            normalized = "https://" + normalized.substring(7);
        }
        movie.setVideoUrl(normalized == null || normalized.isEmpty() ? null : normalized);

        return mapToDto(movieRepository.save(movie));
    }

    @Transactional(readOnly = true)
    public Page<MovieDto> searchMovies(String query, Pageable pageable) {
        return movieRepository.findByTitleContainingIgnoreCaseAndIsHiddenFalse(query, pageable)
                .map(this::mapToDto);
    }

    /**
     * Tráiler oficial de YouTube para una película de TMDB.
     */
    public TrailerDto getTrailer(Integer tmdbId) {
        TmdbService.TrailerInfo info = tmdbService.getTrailer(tmdbId);
        return TrailerDto.builder()
                .tmdbId(tmdbId)
                .key(info != null ? info.key() : null)
                .name(info != null ? info.name() : null)
                .site(info != null ? "YouTube" : null)
                .available(info != null)
                .build();
    }

    public MovieDto mapToDto(Movie movie) {
        return MovieDto.builder()
                .id(movie.getId())
                .tmdbId(movie.getTmdbId())
                .title(movie.getTitle())
                .overview(movie.getOverview())
                .releaseDate(movie.getReleaseDate())
                .posterPath(movie.getPosterPath())
                .backdropPath(movie.getBackdropPath())
                .runtime(movie.getRuntime())
                .voteAverage(movie.getVoteAverage())
                .trailerUrl(movie.getTrailerUrl())
                .videoUrl(movie.getVideoUrl())
                .isHidden(movie.isHidden())
                .genres(movie.getGenres() != null ?
                        movie.getGenres().stream().map(Genre::getName).collect(Collectors.toList()) :
                        null)
                .build();
    }
}
