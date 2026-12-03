package com.streamflix.backend.service;

import com.streamflix.backend.dto.MovieDto;
import com.streamflix.backend.model.Genre;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.repository.GenreRepository;
import com.streamflix.backend.repository.MovieRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Construye el catálogo de tendencias a partir de TMDB y lo persiste en la
 * base de datos para que el resto de la aplicación (búsqueda, recomendaciones)
 * pueda trabajar con los mismos registros.
 */
@Service
public class TrendingService {

    private static final Logger log = LoggerFactory.getLogger(TrendingService.class);

    /**
     * Títulos de prueba solicitados. Se garantiza su presencia aunque no
     * aparezcan en el top de recaudación de 2024/2025.
     */
    private static final List<Integer> CURATED_TMDB_IDS = List.of(
            693134,  // Dune: Parte 2
            872585,  // Oppenheimer
            533535,  // Deadpool & Wolverine
            1022789  // Intensamente 2 (Inside Out 2)
    );

    private static final int CATALOG_SIZE = 24;
    private static final long CACHE_TTL_MS = 10 * 60 * 1000L;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private GenreRepository genreRepository;

    @Autowired
    private TmdbService tmdbService;

    @Autowired
    private MovieService movieService;

    private final Object refreshLock = new Object();

    private volatile List<MovieDto> cache;
    private volatile long cacheExpiresAt;

    @Transactional
    public List<MovieDto> getTrending(int limit) {
        List<MovieDto> catalog = getOrBuildCatalog();
        if (limit > 0 && limit < catalog.size()) {
            return new ArrayList<>(catalog.subList(0, limit));
        }
        return catalog;
    }

    /**
     * Invalida el catalogo en cache (por ejemplo, tras actualizar una video_url).
     */
    public void invalidateCache() {
        synchronized (refreshLock) {
            cache = null;
            cacheExpiresAt = 0L;
        }
    }

    private List<MovieDto> getOrBuildCatalog() {
        long now = System.currentTimeMillis();
        List<MovieDto> current = cache;
        if (current != null && now < cacheExpiresAt) {
            return current;
        }

        synchronized (refreshLock) {
            now = System.currentTimeMillis();
            current = cache;
            if (current != null && now < cacheExpiresAt) {
                return current;
            }

            try {
                List<MovieDto> fresh = buildFromTmdb();
                if (fresh.isEmpty()) {
                    fresh = fallbackFromDatabase();
                }
                if (!fresh.isEmpty()) {
                    cache = fresh;
                    cacheExpiresAt = now + CACHE_TTL_MS;
                }
                return fresh;
            } catch (Exception e) {
                log.error("No se pudo construir el catalogo de tendencias: {}", e.getMessage(), e);
                if (current != null) {
                    return current;
                }
                return fallbackFromDatabase();
            }
        }
    }

    private List<MovieDto> buildFromTmdb() {
        if (!tmdbService.isConfigured()) {
            log.warn("TMDB sin API key: se usara el catalogo local.");
            return fallbackFromDatabase();
        }

        Map<Integer, TmdbService.TmdbMovie> collected = new LinkedHashMap<>();

        // 1) Títulos obligatorios (con runtime y generos completos)
        for (Integer tmdbId : CURATED_TMDB_IDS) {
            TmdbService.TmdbMovie movie = tmdbService.getMovieDetails(tmdbId);
            if (movie != null) {
                collected.put(movie.tmdbId(), movie);
            }
        }

        // 2) Taquilleras reales de 2024/2025
        for (TmdbService.TmdbMovie movie : tmdbService.getTopGrossing(CATALOG_SIZE)) {
            collected.putIfAbsent(movie.tmdbId(), movie);
            if (collected.size() >= CATALOG_SIZE) {
                break;
            }
        }

        if (collected.isEmpty()) {
            return fallbackFromDatabase();
        }

        List<MovieDto> result = new ArrayList<>();
        for (TmdbService.TmdbMovie source : collected.values()) {
            try {
                Movie saved = upsert(source);
                // Un titulo oculto sigue oculto aunque TMDB lo devuelva como tendencia.
                if (saved != null && !saved.isHidden()) {
                    result.add(movieService.mapToDto(saved));
                }
            } catch (Exception e) {
                log.warn("No se pudo guardar '{}' (TMDB {}): {}",
                        source.title(), source.tmdbId(), e.getMessage());
            }
        }
        return result;
    }

    private Movie upsert(TmdbService.TmdbMovie source) {
        Movie movie = movieRepository.findByTmdbId(source.tmdbId()).orElseGet(Movie::new);
        movie.setTmdbId(source.tmdbId());

        if (isNotBlank(source.title())) {
            movie.setTitle(source.title());
        }
        if (isNotBlank(source.overview())) {
            movie.setOverview(source.overview());
        }
        if (isNotBlank(source.posterPath())) {
            movie.setPosterPath(source.posterPath());
        }
        if (isNotBlank(source.backdropPath())) {
            movie.setBackdropPath(source.backdropPath());
        }
        if (isNotBlank(source.releaseDate())) {
            try {
                movie.setReleaseDate(LocalDate.parse(source.releaseDate()));
            } catch (Exception ignored) {
                // Fecha invalida: se conserva la existente
            }
        }
        if (source.voteAverage() != null && source.voteAverage() > 0) {
            movie.setVoteAverage(
                    BigDecimal.valueOf(source.voteAverage()).setScale(2, RoundingMode.HALF_UP)
            );
        }
        if (source.runtime() != null && source.runtime() > 0) {
            movie.setRuntime(source.runtime());
        }

        Set<Genre> genres = resolveGenres(source.genreIds());
        if (!genres.isEmpty()) {
            movie.setGenres(genres);
        }

        if (!isNotBlank(movie.getTitle())) {
            return null;
        }
        return movieRepository.save(movie);
    }

    private Set<Genre> resolveGenres(List<Integer> genreIds) {
        Set<Genre> genres = new HashSet<>();
        if (genreIds == null || genreIds.isEmpty()) {
            return genres;
        }

        Map<Integer, String> names = tmdbService.getGenreNames();
        for (Integer tmdbId : genreIds) {
            if (tmdbId == null) {
                continue;
            }

            Optional<Genre> existing = genreRepository.findByTmdbId(tmdbId);
            if (existing.isPresent()) {
                genres.add(existing.get());
                continue;
            }

            String name = names.get(tmdbId);
            if (!isNotBlank(name)) {
                continue;
            }
            genres.add(genreRepository.save(
                    Genre.builder().tmdbId(tmdbId).name(name).build()
            ));
        }
        return genres;
    }

    private List<MovieDto> fallbackFromDatabase() {
        Map<Long, MovieDto> result = new LinkedHashMap<>();

        for (Integer tmdbId : CURATED_TMDB_IDS) {
            movieRepository.findByTmdbId(tmdbId)
                    .filter(movie -> !movie.isHidden())
                    .map(movieService::mapToDto)
                    .ifPresent(dto -> result.put(dto.getId(), dto));
        }

        if (result.size() < CATALOG_SIZE) {
            Pageable pageable = PageRequest.of(
                    0, CATALOG_SIZE, Sort.by(Sort.Direction.DESC, "voteAverage")
            );
            for (Movie movie : movieRepository.findByIsHiddenFalse(pageable).getContent()) {
                MovieDto dto = movieService.mapToDto(movie);
                result.putIfAbsent(dto.getId(), dto);
                if (result.size() >= CATALOG_SIZE) {
                    break;
                }
            }
        }

        log.warn("Catalogo de tendencias servido desde la base de datos ({} titulos).", result.size());
        return new ArrayList<>(result.values());
    }

    private boolean isNotBlank(String value) {
        return value != null && !value.isBlank() && !"null".equals(value);
    }
}
