package com.streamflix.backend.service;

import com.streamflix.backend.dto.MovieDto;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.repository.MovieRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Carrusel "Tendencias Globales".
 *
 * REGLA DE NEGOCIO (Fase 1): este servicio NUNCA devuelve peliculas que solo
 * existan en TMDB. La fuente de verdad es la base de datos de Lumière y, dentro
 * de ella, unicamente los titulos descargados y reproducibles (video_url
 * valida). Asi el carrusel muestra como maximo las 90 peliculas del catalogo y
 * nunca fichas sin video.
 *
 * TMDB se sigue usando para los trailers (TmdbService), pero no para construir
 * ni rellenar las tendencias.
 */
@Service
public class TrendingService {

    private static final Logger log = LoggerFactory.getLogger(TrendingService.class);

    /** Tope defensivo: el catalogo descargado son 90 titulos. */
    private static final int MAX_CATALOG_SIZE = 100;
    private static final long CACHE_TTL_MS = 10 * 60 * 1000L;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private MovieService movieService;

    private final Object refreshLock = new Object();

    private volatile List<MovieDto> cache;
    private volatile long cacheExpiresAt;

    @Transactional(readOnly = true)
    public List<MovieDto> getTrending(int limit) {
        List<MovieDto> catalog = getOrBuildCatalog();
        if (limit > 0 && limit < catalog.size()) {
            return new ArrayList<>(catalog.subList(0, limit));
        }
        return catalog;
    }

    /**
     * Invalida el catalogo en cache (por ejemplo, tras actualizar una video_url
     * o importar nuevo contenido).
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
                List<MovieDto> fresh = loadFromDatabase();
                if (!fresh.isEmpty()) {
                    cache = fresh;
                    cacheExpiresAt = now + CACHE_TTL_MS;
                }
                return fresh;
            } catch (Exception e) {
                log.error("No se pudo cargar el catalogo de tendencias: {}", e.getMessage(), e);
                return current != null ? current : List.of();
            }
        }
    }

    /**
     * Devuelve solo peliculas que ya existen en nuestra BD, estan visibles y
     * tienen un video descargado/reproducible. El orden es por valoracion.
     */
    private List<MovieDto> loadFromDatabase() {
        Pageable pageable = PageRequest.of(
                0, MAX_CATALOG_SIZE, Sort.by(Sort.Direction.DESC, "voteAverage"));

        List<Movie> movies = movieRepository.findAllWithValidVideo(pageable).getContent();

        List<MovieDto> result = new ArrayList<>(movies.size());
        for (Movie movie : movies) {
            result.add(movieService.mapToDto(movie));
        }

        log.info("Tendencias servidas desde la BD: {} titulos reproducibles.", result.size());
        return result;
    }
}
