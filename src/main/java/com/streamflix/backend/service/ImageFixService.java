package com.streamflix.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.repository.MovieRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ImageFixService {

    private static final Logger log = LoggerFactory.getLogger(ImageFixService.class);

    @Autowired
    private MovieRepository movieRepository;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final ObjectMapper objectMapper = new ObjectMapper();

    // Clave configurada en application.properties / variable TMDB_API_KEY
    @Value("${app.tmdb.api-key:}")
    private String tmdbApiKey;

    @Transactional
    public Map<String, Object> fixImages(int limit) {
        Map<String, Object> response = new HashMap<>();
        long start = System.currentTimeMillis();

        if (tmdbApiKey == null || tmdbApiKey.isBlank() || "TU_API_KEY_AQUI".equals(tmdbApiKey)) {
            response.put("status", "WARNING");
            response.put("message", "Debes configurar app.tmdb.api-key en application.properties con tu API Key real de TMDB.");
            response.put("updatedCount", 0);
            return response;
        }

        List<Movie> movies = movieRepository.findAll();
        int updatedCount = 0;
        int checkedCount = 0;

        for (Movie movie : movies) {
            if (limit > 0 && checkedCount >= limit) break;
            if (movie.getTmdbId() == null) continue;

            checkedCount++;
            try {
                String url = "https://api.themoviedb.org/3/movie/" + movie.getTmdbId() + "?api_key=" + tmdbApiKey;
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(Duration.ofSeconds(4))
                        .GET()
                        .build();

                HttpResponse<String> httpResponse = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

                if (httpResponse.statusCode() == 200) {
                    JsonNode node = objectMapper.readTree(httpResponse.body());
                    String posterPath = node.hasNonNull("poster_path") ? node.get("poster_path").asText() : null;
                    String backdropPath = node.hasNonNull("backdrop_path") ? node.get("backdrop_path").asText() : null;

                    boolean changed = false;
                    if (posterPath != null && !posterPath.equals(movie.getPosterPath())) {
                        movie.setPosterPath(posterPath);
                        changed = true;
                    }
                    if (backdropPath != null && !backdropPath.equals(movie.getBackdropPath())) {
                        movie.setBackdropPath(backdropPath);
                        changed = true;
                    }

                    if (changed) {
                        movieRepository.save(movie);
                        updatedCount++;
                    }
                }

                // Pequeña pausa para respetar rate limits de TMDB
                Thread.sleep(50);

            } catch (Exception e) {
                log.debug("No se pudo actualizar TMDB ID {}: {}", movie.getTmdbId(), e.getMessage());
            }
        }

        long elapsed = System.currentTimeMillis() - start;
        response.put("status", "SUCCESS");
        response.put("checkedCount", checkedCount);
        response.put("updatedCount", updatedCount);
        response.put("elapsedSeconds", elapsed / 1000.0);
        return response;
    }
}
