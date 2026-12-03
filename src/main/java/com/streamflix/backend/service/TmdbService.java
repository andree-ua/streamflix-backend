package com.streamflix.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cliente ligero para la API de TMDB (sin dependencias extra).
 * Cachea las respuestas en memoria para no agotar el rate limit.
 */
@Service
public class TmdbService {

    private static final Logger log = LoggerFactory.getLogger(TmdbService.class);
    private static final String BASE_URL = "https://api.themoviedb.org/3";

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .build();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.tmdb.api-key:}")
    private String apiKey;

    @Value("${app.tmdb.language:es-MX}")
    private String language;

    private final Map<String, CacheEntry<JsonNode>> jsonCache = new ConcurrentHashMap<>();
    private final Map<Integer, CacheEntry<TrailerInfo>> trailerCache = new ConcurrentHashMap<>();
    private volatile CacheEntry<Map<Integer, String>> genreCache;

    public record TmdbMovie(
            int tmdbId,
            String title,
            String originalTitle,
            String overview,
            String releaseDate,
            String posterPath,
            String backdropPath,
            Double voteAverage,
            Double popularity,
            Integer runtime,
            List<Integer> genreIds
    ) {}

    public record TrailerInfo(String key, String name) {}

    private record CacheEntry<T>(T value, Instant expiresAt) {
        boolean isValid() {
            return Instant.now().isBefore(expiresAt);
        }
    }

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank() && !"TU_API_KEY_AQUI".equals(apiKey);
    }

    /**
     * Películas con mayor recaudación estrenadas en 2024/2025.
     */
    public List<TmdbMovie> getTopGrossing(int limit) {
        List<TmdbMovie> movies = new ArrayList<>();
        int page = 1;

        while (movies.size() < limit && page <= 3) {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("sort_by", "revenue.desc");
            params.put("primary_release_date.gte", "2024-01-01");
            params.put("primary_release_date.lte", "2025-12-31");
            params.put("vote_count.gte", "150");
            params.put("include_adult", "false");
            params.put("page", String.valueOf(page));

            JsonNode root = getJson("/discover/movie", params, 600);
            if (root == null) {
                break;
            }

            JsonNode results = root.path("results");
            if (!results.isArray() || results.isEmpty()) {
                break;
            }

            for (JsonNode node : results) {
                TmdbMovie movie = fromNode(node, false);
                if (movie != null) {
                    movies.add(movie);
                }
                if (movies.size() >= limit) {
                    break;
                }
            }
            page++;
        }

        return movies;
    }

    /**
     * Ficha completa de una película (incluye runtime y géneros).
     */
    public TmdbMovie getMovieDetails(int tmdbId) {
        JsonNode node = getJson("/movie/" + tmdbId, Map.of(), 3600);
        if (node == null) {
            return null;
        }
        return fromNode(node, true);
    }

    /**
     * Búsqueda de películas por título. Si se indica un año, TMDB filtra por
     * año de estreno principal (útil para desambiguar remakes).
     */
    public List<TmdbMovie> searchMovies(String query, Integer year) {
        return searchMovies(query, year, null);
    }

    /**
     * Variante que permite forzar el idioma de búsqueda. La búsqueda en es-MX
     * cubre los títulos locales, pero algunos títulos en inglés sólo aparecen
     * con en-US.
     */
    public List<TmdbMovie> searchMovies(String query, Integer year, String searchLanguage) {
        if (query == null || query.isBlank() || !isConfigured()) {
            return List.of();
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("query", query);
        params.put("include_adult", "false");
        if (year != null) {
            params.put("year", String.valueOf(year));
        }
        if (searchLanguage != null && !searchLanguage.isBlank()) {
            params.put("language", searchLanguage);
        }

        JsonNode root = getJson("/search/movie", params, 86400);
        List<TmdbMovie> results = new ArrayList<>();
        if (root == null) {
            return results;
        }
        for (JsonNode node : root.path("results")) {
            TmdbMovie movie = fromNode(node, false);
            if (movie != null) {
                results.add(movie);
            }
        }
        return results;
    }

    /**
     * Nombres canónicos (inglés) de los géneros, para reutilizar los ya
     * existentes en la base de datos y no crear duplicados.
     */
    public Map<Integer, String> getGenreNames() {
        CacheEntry<Map<Integer, String>> cached = genreCache;
        if (cached != null && cached.isValid()) {
            return cached.value();
        }

        JsonNode root = getJson("/genre/movie/list", Map.of("language", "en-US"), 86400);
        Map<Integer, String> names = new HashMap<>();
        if (root != null) {
            for (JsonNode genre : root.path("genres")) {
                if (genre.hasNonNull("id") && genre.hasNonNull("name")) {
                    names.put(genre.get("id").asInt(), genre.get("name").asText());
                }
            }
        }

        if (!names.isEmpty()) {
            genreCache = new CacheEntry<>(names, Instant.now().plusSeconds(86400));
        }
        return names;
    }

    /**
     * Devuelve el tráiler oficial de YouTube (o teaser como último recurso).
     */
    public TrailerInfo getTrailer(Integer tmdbId) {
        if (tmdbId == null || !isConfigured()) {
            return null;
        }

        CacheEntry<TrailerInfo> cached = trailerCache.get(tmdbId);
        if (cached != null && cached.isValid()) {
            return cached.value();
        }

        TrailerInfo info = fetchTrailer(tmdbId, language);
        if (info == null && !"en-US".equalsIgnoreCase(language)) {
            info = fetchTrailer(tmdbId, "en-US");
        }

        // Solo cacheamos resultados válidos: un fallo transitorio de TMDB no
        // debe dejar el tráiler bloqueado durante horas.
        if (info != null) {
            trailerCache.put(tmdbId, new CacheEntry<>(info, Instant.now().plusSeconds(21600)));
        }
        return info;
    }

    private TrailerInfo fetchTrailer(int tmdbId, String lang) {
        JsonNode root = getJson("/movie/" + tmdbId + "/videos", Map.of("language", lang), 3600);
        if (root == null) {
            return null;
        }

        JsonNode results = root.path("results");
        if (!results.isArray()) {
            return null;
        }

        String langPrefix = lang != null && lang.length() >= 2 ? lang.substring(0, 2) : "";
        JsonNode best = null;
        int bestScore = -1;

        for (JsonNode video : results) {
            if (!"YouTube".equalsIgnoreCase(video.path("site").asText())) {
                continue;
            }

            String type = video.path("type").asText();
            int typeScore;
            if ("Trailer".equalsIgnoreCase(type)) {
                typeScore = 3;
            } else if ("Teaser".equalsIgnoreCase(type)) {
                typeScore = 2;
            } else {
                continue;
            }

            int score = typeScore * 2;
            if (video.path("official").asBoolean(false)) {
                score += 2;
            }
            if (langPrefix.equalsIgnoreCase(video.path("iso_639_1").asText(""))) {
                score += 1;
            }

            if (score > bestScore) {
                bestScore = score;
                best = video;
            }
        }

        if (best == null || !best.hasNonNull("key")) {
            return null;
        }

        return new TrailerInfo(
                best.get("key").asText(),
                best.path("name").asText("Tráiler oficial")
        );
    }

    private TmdbMovie fromNode(JsonNode node, boolean detailed) {
        if (node == null || !node.hasNonNull("id")) {
            return null;
        }

        String title = node.path("title").asText(
                node.path("original_title").asText("")
        );
        if (title == null || title.isBlank()) {
            return null;
        }

        String originalTitle = node.path("original_title").asText(title);

        List<Integer> genreIds = new ArrayList<>();
        if (detailed) {
            for (JsonNode genre : node.path("genres")) {
                if (genre.hasNonNull("id")) {
                    genreIds.add(genre.get("id").asInt());
                }
            }
        } else {
            for (JsonNode genreId : node.path("genre_ids")) {
                if (genreId.isNumber()) {
                    genreIds.add(genreId.asInt());
                }
            }
        }

        Integer runtime = null;
        if (node.path("runtime").isNumber()) {
            int value = node.get("runtime").asInt();
            runtime = value > 0 ? value : null;
        }

        Double voteAverage = node.path("vote_average").isNumber()
                ? node.get("vote_average").asDouble()
                : null;

        Double popularity = node.path("popularity").isNumber()
                ? node.get("popularity").asDouble()
                : null;

        return new TmdbMovie(
                node.get("id").asInt(),
                title,
                originalTitle,
                node.path("overview").asText(""),
                node.path("release_date").asText(null),
                node.hasNonNull("poster_path") ? node.get("poster_path").asText() : null,
                node.hasNonNull("backdrop_path") ? node.get("backdrop_path").asText() : null,
                voteAverage,
                popularity,
                runtime,
                genreIds
        );
    }

    private JsonNode getJson(String path, Map<String, String> extraParams, long ttlSeconds) {
        if (!isConfigured()) {
            return null;
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("api_key", apiKey);
        params.put("language", language);
        if (extraParams != null) {
            params.putAll(extraParams);
        }

        String cacheKey = path + "?" + params.entrySet().stream()
                .filter(entry -> !"api_key".equals(entry.getKey()))
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .sorted()
                .reduce((a, b) -> a + "&" + b)
                .orElse("");

        CacheEntry<JsonNode> cached = jsonCache.get(cacheKey);
        if (cached != null && cached.isValid()) {
            return cached.value();
        }

        try {
            String query = params.entrySet().stream()
                    .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                    .reduce((a, b) -> a + "&" + b)
                    .orElse("");

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(BASE_URL + path + "?" + query))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString()
            );

            if (response.statusCode() != 200) {
                log.warn("TMDB {} devolvio HTTP {}", path, response.statusCode());
                return null;
            }

            JsonNode node = objectMapper.readTree(response.body());
            jsonCache.put(cacheKey, new CacheEntry<>(node, Instant.now().plusSeconds(ttlSeconds)));
            return node;
        } catch (Exception e) {
            log.warn("TMDB {} no disponible: {}", path, e.getMessage());
            return null;
        }
    }

    private String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
