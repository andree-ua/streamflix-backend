package com.streamflix.backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.streamflix.backend.model.Genre;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.model.Rating;
import com.streamflix.backend.model.User;
import com.streamflix.backend.repository.GenreRepository;
import com.streamflix.backend.repository.MovieRepository;
import com.streamflix.backend.repository.RatingRepository;
import com.streamflix.backend.repository.UserRepository;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.io.FileReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class DataSeederService {

    private static final Logger log = LoggerFactory.getLogger(DataSeederService.class);

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private GenreRepository genreRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RatingRepository ratingRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * Referencia al propio bean a través del proxy de Spring. Necesaria para
     * que las llamadas internas (seedAll -> seedRatings) respeten @Transactional;
     * una llamada directa this.seedRatings(...) se salta el interceptor.
     */
    @Autowired
    @Lazy
    private DataSeederService self;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public Map<String, Object> seedAll(int maxMovies, int maxRatings) {
        Map<String, Object> result = new LinkedHashMap<>();
        long start = System.currentTimeMillis();

        File moviesFile = resolveDataFile("movies_metadata.csv");
        File linksFile = resolveDataFile("links_small.csv");
        File ratingsFile = resolveDataFile("ratings_small.csv");

        int moviesSeeded = 0;
        if (moviesFile.exists()) {
            moviesSeeded = seedMovies(moviesFile, maxMovies);
        } else {
            log.warn("Archivo no encontrado: {}", moviesFile.getAbsolutePath());
        }

        int ratingsSeeded = 0;
        if (ratingsFile.exists()) {
            // Via proxy: el @Transactional de seedRatings debe aplicarse aunque
            // la invocación venga de otro método de esta misma clase.
            ratingsSeeded = self.seedRatings(ratingsFile, linksFile, maxRatings);
        } else {
            log.warn("Archivo no encontrado: {}", ratingsFile.getAbsolutePath());
        }

        long elapsed = System.currentTimeMillis() - start;
        result.put("status", "SUCCESS");
        result.put("moviesSeeded", moviesSeeded);
        result.put("ratingsSeeded", ratingsSeeded);
        result.put("elapsedSeconds", elapsed / 1000.0);
        return result;
    }

    private File resolveDataFile(String filename) {
        String[] potentialPaths = {
            "../data/" + filename,
            "data/" + filename,
            "../../data/" + filename,
            "c:/Proyectos/StreamFlix/data/" + filename
        };
        for (String p : potentialPaths) {
            File f = new File(p);
            if (f.exists()) {
                return f;
            }
        }
        return new File("../data/" + filename);
    }

    @Transactional
    public int seedMovies(File csvFile, int limit) {
        log.info("Iniciando seed de películas desde {}", csvFile.getAbsolutePath());
        int count = 0;

        // Cargar mapa de géneros existentes
        Map<Integer, Genre> genreCache = new HashMap<>();
        for (Genre g : genreRepository.findAll()) {
            if (g.getTmdbId() != null) {
                genreCache.put(g.getTmdbId(), g);
            }
        }

        // Cargar set de tmdb_id de películas existentes para evitar duplicados
        Set<Integer> existingTmdbIds = new HashSet<>();
        for (Movie m : movieRepository.findAll()) {
            if (m.getTmdbId() != null) {
                existingTmdbIds.add(m.getTmdbId());
            }
        }

        List<Movie> batch = new ArrayList<>();
        int batchSize = 500;

        try (Reader reader = new FileReader(csvFile, StandardCharsets.UTF_8);
             CSVParser parser = CSVFormat.DEFAULT
                     .builder()
                     .setHeader()
                     .setSkipHeaderRecord(true)
                     .setIgnoreHeaderCase(true)
                     .setTrim(true)
                     .build()
                     .parse(reader)) {

            for (CSVRecord record : parser) {
                if (limit > 0 && count >= limit) {
                    break;
                }

                try {
                    String title = record.isSet("title") ? record.get("title") : null;
                    String overview = record.isSet("overview") ? record.get("overview") : null;
                    String releaseDateStr = record.isSet("release_date") ? record.get("release_date") : null;
                    String idStr = record.isSet("id") ? record.get("id") : null;

                    // Filtro obligatorio: título, sinopsis y fecha válidos
                    if (title == null || title.isBlank() || overview == null || overview.isBlank() ||
                            releaseDateStr == null || releaseDateStr.isBlank()) {
                        continue;
                    }

                    LocalDate releaseDate;
                    try {
                        releaseDate = LocalDate.parse(releaseDateStr, DateTimeFormatter.ISO_LOCAL_DATE);
                    } catch (Exception ex) {
                        continue; // Fecha inválida, omitir
                    }

                    Integer tmdbId = null;
                    try {
                        tmdbId = Integer.parseInt(idStr);
                    } catch (Exception ex) {
                        continue;
                    }

                    if (existingTmdbIds.contains(tmdbId)) {
                        continue;
                    }

                    String posterPath = record.isSet("poster_path") ? record.get("poster_path") : null;
                    String backdropPath = null;
                    Integer runtime = null;
                    if (record.isSet("runtime")) {
                        try {
                            double r = Double.parseDouble(record.get("runtime"));
                            runtime = (int) Math.round(r);
                        } catch (Exception ignored) {}
                    }

                    BigDecimal voteAverage = null;
                    if (record.isSet("vote_average")) {
                        try {
                            voteAverage = new BigDecimal(record.get("vote_average"));
                        } catch (Exception ignored) {}
                    }

                    // Parsear géneros (formato JSON en el CSV: [{'id': 16, 'name': 'Animation'}, ...])
                    Set<Genre> movieGenres = new HashSet<>();
                    if (record.isSet("genres")) {
                        String genresRaw = record.get("genres");
                        if (genresRaw != null && !genresRaw.isBlank() && genresRaw.startsWith("[")) {
                            // Reemplazar comillas simples con dobles si no es json estricto
                            String json = genresRaw.replace("'", "\"");
                            try {
                                List<Map<String, Object>> list = objectMapper.readValue(json, new TypeReference<>() {});
                                for (Map<String, Object> item : list) {
                                    Object gIdObj = item.get("id");
                                    Object gNameObj = item.get("name");
                                    if (gIdObj != null && gNameObj != null) {
                                        Integer gTmdbId = ((Number) gIdObj).intValue();
                                        String gName = gNameObj.toString();
                                        Genre genre = genreCache.get(gTmdbId);
                                        if (genre == null) {
                                            genre = Genre.builder().tmdbId(gTmdbId).name(gName).build();
                                            genre = genreRepository.save(genre);
                                            genreCache.put(gTmdbId, genre);
                                        }
                                        movieGenres.add(genre);
                                    }
                                }
                            } catch (Exception e) {
                                // Ignorar error de parsing puntual de géneros
                            }
                        }
                    }

                    Movie movie = Movie.builder()
                            .tmdbId(tmdbId)
                            .title(title)
                            .overview(overview)
                            .releaseDate(releaseDate)
                            .posterPath(posterPath)
                            .backdropPath(backdropPath)
                            .runtime(runtime)
                            .voteAverage(voteAverage)
                            .genres(movieGenres)
                            .build();

                    batch.add(movie);
                    existingTmdbIds.add(tmdbId);
                    count++;

                    if (batch.size() >= batchSize) {
                        movieRepository.saveAll(batch);
                        batch.clear();
                        log.info("Guardadas {} películas...", count);
                    }

                } catch (Exception e) {
                    log.debug("Error procesando fila de película: {}", e.getMessage());
                }
            }

            if (!batch.isEmpty()) {
                movieRepository.saveAll(batch);
                batch.clear();
            }

            log.info("Seeder de películas finalizado. Total insertadas: {}", count);
        } catch (Exception e) {
            log.error("Error leyendo movies_metadata.csv", e);
            throw new RuntimeException("Error en seed de películas: " + e.getMessage(), e);
        }

        return count;
    }

    @Transactional
    public int seedRatings(File ratingsFile, File linksFile, int limit) {
        log.info("Iniciando seed de ratings optimizado con JdbcTemplate desde {}", ratingsFile.getAbsolutePath());
        int count = 0;

        // Construir mapa de movieId de MovieLens -> tmdbId usando links_small.csv si existe
        Map<Integer, Integer> movieLensToTmdb = new HashMap<>();
        if (linksFile != null && linksFile.exists()) {
            try (Reader r = new FileReader(linksFile, StandardCharsets.UTF_8);
                 CSVParser lp = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build().parse(r)) {
                for (CSVRecord rec : lp) {
                    try {
                        int mlId = Integer.parseInt(rec.get("movieId"));
                        String tmdbStr = rec.get("tmdbId");
                        if (tmdbStr != null && !tmdbStr.isBlank()) {
                            movieLensToTmdb.put(mlId, Integer.parseInt(tmdbStr));
                        }
                    } catch (Exception ignored) {}
                }
            } catch (Exception e) {
                log.warn("No se pudo parsear links_small.csv: {}", e.getMessage());
            }
        }

        // Cache de IDs de películas en la BD: tmdbId -> movie_id interna
        Map<Integer, Long> tmdbToDbId = new HashMap<>();
        Map<Long, Long> dbIdToDbId = new HashMap<>();
        jdbcTemplate.query("SELECT id, tmdb_id FROM movies", rs -> {
            long id = rs.getLong("id");
            int tmdb = rs.getInt("tmdb_id");
            if (!rs.wasNull()) {
                tmdbToDbId.put(tmdb, id);
            }
            dbIdToDbId.put(id, id);
        });

        // Cache de usuarios existentes: email -> user_id
        Map<String, Long> userCache = new HashMap<>();
        jdbcTemplate.query("SELECT id, email FROM users", rs -> {
            userCache.put(rs.getString("email"), rs.getLong("id"));
        });

        String defaultPassHash = passwordEncoder.encode("12345678");

        List<Object[]> ratingBatch = new ArrayList<>();
        int batchSize = 1000;

        try (Reader reader = new FileReader(ratingsFile, StandardCharsets.UTF_8);
             CSVParser parser = CSVFormat.DEFAULT
                     .builder()
                     .setHeader()
                     .setSkipHeaderRecord(true)
                     .setIgnoreHeaderCase(true)
                     .setTrim(true)
                     .build()
                     .parse(reader)) {

            for (CSVRecord record : parser) {
                if (limit > 0 && count >= limit) {
                    break;
                }

                try {
                    int mlUserId = Integer.parseInt(record.get("userId"));
                    int mlMovieId = Integer.parseInt(record.get("movieId"));
                    BigDecimal ratingVal = new BigDecimal(record.get("rating"));

                    Long dbMovieId = null;
                    Integer tmdbId = movieLensToTmdb.get(mlMovieId);
                    if (tmdbId != null) {
                        dbMovieId = tmdbToDbId.get(tmdbId);
                    }
                    if (dbMovieId == null) {
                        dbMovieId = dbIdToDbId.get((long) mlMovieId);
                    }

                    if (dbMovieId == null) {
                        continue;
                    }

                    // Encontrar o crear usuario
                    String userEmail = "user" + mlUserId + "@streamflix.com";
                    Long dbUserId = userCache.get(userEmail);
                    if (dbUserId == null) {
                        jdbcTemplate.update(
                                "INSERT INTO users (email, name, password_hash, role, status, requires_password_change, created_at, updated_at) "
                                        + "VALUES (?, ?, ?, 'CLIENTE', 'ACTIVE', FALSE, NOW(), NOW())",
                                userEmail, "User " + mlUserId, defaultPassHash
                        );
                        dbUserId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, userEmail);
                        userCache.put(userEmail, dbUserId);
                    }

                    ratingBatch.add(new Object[]{dbUserId, dbMovieId, ratingVal});
                    count++;

                    if (ratingBatch.size() >= batchSize) {
                        jdbcTemplate.batchUpdate(
                                "INSERT IGNORE INTO ratings (user_id, movie_id, rating, created_at) VALUES (?, ?, ?, NOW())",
                                ratingBatch
                        );
                        ratingBatch.clear();
                        log.info("Guardadas {} calificaciones...", count);
                    }
                } catch (Exception e) {
                    log.debug("Error procesando fila de rating: {}", e.getMessage());
                }
            }

            if (!ratingBatch.isEmpty()) {
                jdbcTemplate.batchUpdate(
                        "INSERT IGNORE INTO ratings (user_id, movie_id, rating, created_at) VALUES (?, ?, ?, NOW())",
                        ratingBatch
                );
                ratingBatch.clear();
            }

            log.info("Seeder de calificaciones finalizado. Total insertadas: {}", count);
        } catch (Exception e) {
            log.error("Error leyendo ratings_small.csv", e);
            throw new RuntimeException("Error en seed de ratings: " + e.getMessage(), e);
        }

        return count;
    }
}
