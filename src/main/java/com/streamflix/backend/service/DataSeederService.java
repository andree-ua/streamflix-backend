package com.streamflix.backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.streamflix.backend.model.Genre;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.model.Profile;
import com.streamflix.backend.model.Rating;
import com.streamflix.backend.model.Role;
import com.streamflix.backend.model.Status;
import com.streamflix.backend.model.User;
import com.streamflix.backend.model.WatchHistory;
import com.streamflix.backend.repository.GenreRepository;
import com.streamflix.backend.repository.MovieRepository;
import com.streamflix.backend.repository.RatingRepository;
import com.streamflix.backend.repository.UserRepository;
import com.streamflix.backend.repository.WatchHistoryRepository;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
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
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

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
    private WatchHistoryRepository watchHistoryRepository;

    @Autowired
    private ProfileService profileService;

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
            log.warn("Archivo no encontrado: {}. Se usaran las peliculas ya existentes en la BD.",
                    moviesFile.getAbsolutePath());
        }

        int ratingsSeeded = 0;
        int usersSeeded = 0;
        int watchHistorySeeded = 0;
        String mode = "CSV";

        // En Render el contenedor no incluye /data. Si no hay CSV de ratings,
        // generamos usuarios, calificaciones e historial directamente en Java
        // sobre las peliculas que ya existen en la base de datos.
        if (ratingsFile.exists() && ratingsFile.length() > 0) {
            // Via proxy: el @Transactional de seedRatings debe aplicarse aunque
            // la invocación venga de otro método de esta misma clase.
            ratingsSeeded = self.seedRatings(ratingsFile, linksFile, maxRatings);
        } else {
            log.warn("CSV de ratings no disponible ({}). Activando seed ficticio en Java.",
                    ratingsFile.getAbsolutePath());
            mode = "FAKE_JAVA";
            Map<String, Object> fakeStats = self.seedFakeData(maxRatings);
            usersSeeded = toInt(fakeStats.get("usersCreated"));
            ratingsSeeded = toInt(fakeStats.get("ratingsCreated"));
            watchHistorySeeded = toInt(fakeStats.get("watchHistoryCreated"));
            result.put("moviesAvailable", fakeStats.get("moviesAvailable"));
            result.put("usersAvailable", fakeStats.get("usersAvailable"));
            if (fakeStats.get("warning") != null) {
                result.put("warning", fakeStats.get("warning"));
            }
        }

        long elapsed = System.currentTimeMillis() - start;
        result.put("status", "SUCCESS");
        result.put("mode", mode);
        result.put("moviesSeeded", moviesSeeded);
        result.put("usersSeeded", usersSeeded);
        result.put("ratingsSeeded", ratingsSeeded);
        result.put("watchHistorySeeded", watchHistorySeeded);
        result.put("elapsedSeconds", elapsed / 1000.0);
        return result;
    }

    private static int toInt(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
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

    /**
     * Datos de demostración generados en Java, sin depender de CSV ni del
     * sistema de archivos del contenedor. Usa las películas que ya existen en
     * producción y alimenta:
     *  - 5 cuentas CLIENTE activas (clave: 12345678)
     *  - ratings sobre todo el catálogo, con un núcleo común para que el
     *    filtrado colaborativo tenga usuarios similares
     *  - un perfil por cuenta y 8 registros de WatchHistory por perfil
     *
     * Es idempotente: si se vuelve a ejecutar, reutiliza usuarios/ratings y
     * solo completa lo que falte.
     *
     * No se ejecuta dentro de una única transacción: así un fallo al insertar
     * watch_history (por la columna legacy user_id NOT NULL) no revierte los
     * usuarios, perfiles ni ratings ya confirmados.
     */
    public Map<String, Object> seedFakeData(int maxRatings) {
        Map<String, Object> stats = new LinkedHashMap<>();
        List<Movie> movies = movieRepository.findAllWithValidVideoForAdmin();
        stats.put("moviesAvailable", movies.size());

        if (movies.isEmpty()) {
            log.warn("No hay peliculas con video en la BD; no se pueden generar ratings ficticios.");
            stats.put("usersCreated", 0);
            stats.put("usersAvailable", 0);
            stats.put("ratingsCreated", 0);
            stats.put("watchHistoryCreated", 0);
            return stats;
        }

        List<FakeUser> definitions = List.of(
                new FakeUser("demo1@streamflix.com", "Demo Ana", "912345671", 26),
                new FakeUser("demo2@streamflix.com", "Demo Bruno", "912345672", 31),
                new FakeUser("demo3@streamflix.com", "Demo Carla", "912345673", 24),
                new FakeUser("demo4@streamflix.com", "Demo Diego", "912345674", 38),
                new FakeUser("demo5@streamflix.com", "Demo Elena", "912345675", 29)
        );

        // Un solo hash BCrypt para las 5 cuentas demo = clave "12345678".
        String defaultPassHash = passwordEncoder.encode("12345678");
        Random random = new Random(20261204L);
        int ratingBudget = maxRatings > 0 ? maxRatings : Integer.MAX_VALUE;
        int usersCreated = 0;

        List<User> demoUsers = new ArrayList<>();
        for (FakeUser definition : definitions) {
            User user = userRepository.findByEmail(definition.email()).orElse(null);
            if (user == null) {
                user = User.builder()
                        .name(definition.name())
                        .email(definition.email())
                        .phoneNumber(definition.phone())
                        .passwordHash(defaultPassHash)
                        .role(Role.CLIENTE)
                        .status(Status.ACTIVE)
                        .requiresPasswordChange(false)
                        .age(definition.age())
                        .paymentMethod("YAPE")
                        .expirationDate(LocalDateTime.now().plusDays(365))
                        .build();
                user = userRepository.save(user);
                usersCreated++;
            }
            demoUsers.add(user);
        }

        // Perfil por cuenta: los ratings y el historial se guardan por perfil.
        Map<Long, Profile> profileByUser = new LinkedHashMap<>();
        for (User user : demoUsers) {
            profileByUser.put(user.getId(), profileService.ensureDefaultProfile(user));
        }

        // Ratings ya existentes, para no violar la clave única. Se unen los del
        // perfil y los de la cuenta (datos legacy con profile_id NULL).
        Map<Long, Set<Long>> ratedMovieIdsByProfile = new LinkedHashMap<>();
        for (User user : demoUsers) {
            Profile profile = profileByUser.get(user.getId());
            Set<Long> rated = new HashSet<>();
            ratingRepository.findByProfileId(profile.getId(), PageRequest.of(0, 5000))
                    .getContent().stream()
                    .map(r -> r.getMovie().getId())
                    .forEach(rated::add);
            ratingRepository.findByUserId(user.getId(), PageRequest.of(0, 5000))
                    .getContent().stream()
                    .map(r -> r.getMovie().getId())
                    .forEach(rated::add);
            ratedMovieIdsByProfile.put(profile.getId(), rated);
        }

        List<Rating> pendingRatings = new ArrayList<>();
        int ratingsCreated = 0;

        // Núcleo común: todos los perfiles califican las mismas películas para
        // que la similitud del coseno tenga intersección suficiente.
        int commonCore = Math.min(15, movies.size());
        for (int i = 0; i < commonCore && ratingsCreated < ratingBudget; i++) {
            for (User user : demoUsers) {
                if (ratingsCreated >= ratingBudget) break;
                Profile profile = profileByUser.get(user.getId());
                if (addFakeRating(profile, user, movies.get(i), random,
                        ratedMovieIdsByProfile, pendingRatings)) {
                    ratingsCreated++;
                }
            }
        }

        // Cobertura del resto del catálogo: cada película recibe al menos un
        // rating (round-robin), sin que un perfil las califique todas.
        for (int i = commonCore; i < movies.size() && ratingsCreated < ratingBudget; i++) {
            User user = demoUsers.get(i % demoUsers.size());
            Profile profile = profileByUser.get(user.getId());
            if (addFakeRating(profile, user, movies.get(i), random,
                    ratedMovieIdsByProfile, pendingRatings)) {
                ratingsCreated++;
            }
        }

        // Relleno aleatorio hasta ~30 ratings por perfil, dejando siempre
        // películas sin calificar para que el motor tenga algo que recomendar.
        int targetRatingsPerUser = Math.min(30, Math.max(1, movies.size() - 10));
        for (User user : demoUsers) {
            if (ratingsCreated >= ratingBudget) break;

            Profile profile = profileByUser.get(user.getId());
            Set<Long> rated = ratedMovieIdsByProfile.get(profile.getId());
            List<Movie> shuffled = new ArrayList<>(movies);
            Collections.shuffle(shuffled, random);

            for (Movie movie : shuffled) {
                if (ratingsCreated >= ratingBudget || rated.size() >= targetRatingsPerUser) {
                    break;
                }
                if (addFakeRating(profile, user, movie, random,
                        ratedMovieIdsByProfile, pendingRatings)) {
                    ratingsCreated++;
                }
            }
        }

        if (!pendingRatings.isEmpty()) {
            ratingRepository.saveAll(pendingRatings);
        }

        // Historial: 8 películas reproducidas por cada perfil demo.
        // Aislado en su propio try-catch: si la migración legacy mantiene
        // watch_history.user_id como NOT NULL, el seed continúa sin rollback.
        int watchHistoryCreated = 0;
        String warning = null;
        try {
            List<WatchHistory> histories = new ArrayList<>();
            for (User user : demoUsers) {
                Profile profile = profileByUser.get(user.getId());
                Set<Long> alreadyWatched = watchHistoryRepository
                        .findByProfileIdOrderByLastWatchedAtDesc(profile.getId(), PageRequest.of(0, 2000))
                        .getContent().stream()
                        .map(history -> history.getMovie().getId())
                        .collect(Collectors.toSet());

                List<Movie> shuffled = new ArrayList<>(movies);
                Collections.shuffle(shuffled, random);
                int targetHistory = Math.min(8, movies.size());
                int createdForUser = 0;

                for (Movie movie : shuffled) {
                    if (createdForUser >= targetHistory) break;
                    if (!alreadyWatched.add(movie.getId())) continue;

                    int totalSeconds = movie.getRuntime() != null && movie.getRuntime() > 0
                            ? movie.getRuntime() * 60
                            : 5400;
                    int watchedSeconds = (int) Math.round(
                            totalSeconds * (0.25 + random.nextDouble() * 0.75));
                    boolean completed = random.nextDouble() < 0.65;

                    histories.add(WatchHistory.builder()
                            .profile(profile)
                            .movie(movie)
                            .watchedSeconds(completed ? totalSeconds : Math.max(60, watchedSeconds))
                            .completed(completed)
                            .lastWatchedAt(LocalDateTime.now()
                                    .minusDays(random.nextInt(21))
                                    .minusMinutes(random.nextInt(1440)))
                            .build());
                    createdForUser++;
                }
            }

            if (!histories.isEmpty()) {
                watchHistoryRepository.saveAll(histories);
                watchHistoryCreated = histories.size();
            }
        } catch (Exception e) {
            log.warn("watch_history no insertado por restricción legacy: {}", e.getMessage());
            warning = "watch_history no insertado por restricción legacy";
            watchHistoryCreated = 0;
        }

        stats.put("usersCreated", usersCreated);
        stats.put("usersAvailable", demoUsers.size());
        stats.put("ratingsCreated", ratingsCreated);
        stats.put("watchHistoryCreated", watchHistoryCreated);
        if (warning != null) {
            stats.put("warning", warning);
        }

        log.info("Seed ficticio completado: {} usuarios nuevos, {} ratings, {} historiales, {} peliculas disponibles.",
                usersCreated, ratingsCreated, watchHistoryCreated, movies.size());
        return stats;
    }

    private boolean addFakeRating(Profile profile, User user, Movie movie, Random random,
                                  Map<Long, Set<Long>> ratedMovieIdsByProfile,
                                  List<Rating> pendingRatings) {
        Set<Long> rated = ratedMovieIdsByProfile.get(profile.getId());
        if (rated == null || !rated.add(movie.getId())) {
            return false;
        }

        BigDecimal value = BigDecimal.valueOf(3.0 + random.nextInt(5) * 0.5);
        pendingRatings.add(Rating.builder()
                .user(user)
                .profile(profile)
                .movie(movie)
                .rating(value)
                .build());
        return true;
    }

    private record FakeUser(String email, String name, String phone, int age) {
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
