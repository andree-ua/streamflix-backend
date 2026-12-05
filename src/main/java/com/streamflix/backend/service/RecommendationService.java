package com.streamflix.backend.service;

import com.streamflix.backend.dto.MovieDto;
import com.streamflix.backend.dto.RecommendationDto;
import com.streamflix.backend.model.*;
import com.streamflix.backend.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class RecommendationService {

    private static final Logger log = LoggerFactory.getLogger(RecommendationService.class);

    /**
     * Tope de candidatos que el motor carga en memoria por peticion.
     * Render free tiene 512 MB: procesar todo el catalogo con findAll() puede
     * provocar OutOfMemory. 100 es suficiente para un Top N de hasta 50.
     */
    private static final int MAX_CANDIDATE_POOL = 100;

    /** Tope duro de recomendaciones devueltas, aunque el cliente pida mas. */
    private static final int MAX_RECOMMENDATIONS = 50;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private ProfileRepository profileRepository;

    @Autowired
    private RatingRepository ratingRepository;

    @Autowired
    private WatchHistoryRepository watchHistoryRepository;

    @Autowired
    private RecommendationLogService recommendationLogService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private DecisionTreeNode rootDecisionTree;

    @PostConstruct
    public void initDecisionTree() {
        buildDecisionTree();
    }

    /**
     * Construcción recursiva del Árbol de Decisión basado en las reglas del curso:
     * Nivel 1: ¿El perfil no tiene ninguna calificación? -> Top Tendencias (Leaf).
     * Nivel 2: ¿Tiene entre 1 y 4 calificaciones? -> Filtrado por Contenido (Leaf),
     *          para que los primeros "Me gusta" ya personalicen las recomendaciones.
     * Nivel 3: Si tiene >= 5 calificaciones -> ¿Usuario es menor de 18 años?
     *          -> Si es menor de 18: Filtrar género favorito excluyendo Horror/Thriller/Adultos (Leaf).
     *          -> Si es >= 18: Recomendar por Género Favorito + Filtrado Colaborativo (Leaf).
     */
    private void buildDecisionTree() {
        // Nodos Hoja (Estrategias)
        DecisionTreeNode leafTopTrending = new DecisionTreeNode("TopTendencias",
                (profile, user, watched, ratings, topGenres, service, limit) ->
                        service.getTopTrendingRecommendations(user, watched, limit,
                                "Árbol de Decisión: Perfil sin calificaciones -> Top Tendencias mejor valoradas.")
        );

        DecisionTreeNode leafFirstRatings = new DecisionTreeNode("RecomendacionPrimerasCalificaciones",
                (profile, user, watched, ratings, topGenres, service, limit) ->
                        service.getContentBasedRecommendations(profile, limit)
        );

        DecisionTreeNode leafUnder18Family = new DecisionTreeNode("RecomendacionMenores18",
                (profile, user, watched, ratings, topGenres, service, limit) ->
                        service.getContentBasedForMinor(user, watched, topGenres, limit,
                                "Árbol de Decisión: Usuario menor de 18 años -> Recomendación por género favorito excluyendo contenido para adultos o terror.")
        );

        DecisionTreeNode leafAdultHybrid = new DecisionTreeNode("RecomendacionAdultoHibrida",
                (profile, user, watched, ratings, topGenres, service, limit) -> {
                    // Intenta primero colaborativo, si no hay suficiente, complementa con contenido
                    List<RecommendationDto> colab = service.getCollaborativeRecommendations(
                            profile.getId(), user.getId(), limit);
                    if (colab.size() >= limit) {
                        return colab;
                    }
                    List<RecommendationDto> content = service.getContentBasedRecommendations(
                            profile, limit - colab.size());
                    List<RecommendationDto> combined = new ArrayList<>(colab);
                    Set<Long> existingIds = colab.stream().map(r -> r.getMovie().getId()).collect(Collectors.toSet());
                    for (RecommendationDto cd : content) {
                        if (!existingIds.contains(cd.getMovie().getId())) {
                            combined.add(cd);
                        }
                    }
                    return combined;
                }
        );

        // Nodos de Decisión
        DecisionTreeNode nodeAgeCheck = new DecisionTreeNode("CheckEdadMenor18",
                (profile, user, watched, ratings, topGenres) -> user.getAge() != null && user.getAge() < 18
        );
        nodeAgeCheck.setLeft(leafUnder18Family);
        nodeAgeCheck.setRight(leafAdultHybrid);

        DecisionTreeNode nodeWithoutRatings = new DecisionTreeNode("CheckSinCalificaciones",
                (profile, user, watched, ratings, topGenres) -> ratings.isEmpty()
        );
        nodeWithoutRatings.setLeft(leafTopTrending);
        nodeWithoutRatings.setRight(leafFirstRatings);

        DecisionTreeNode nodeRatingCountCheck = new DecisionTreeNode("CheckCalificacionesMenorA5",
                (profile, user, watched, ratings, topGenres) -> ratings.size() < 5
        );
        nodeRatingCountCheck.setLeft(nodeWithoutRatings);
        nodeRatingCountCheck.setRight(nodeAgeCheck);

        this.rootDecisionTree = nodeRatingCountCheck;
    }

    /**
     * Endpoint central para obtener recomendaciones según el algoritmo especificado.
     */
    /**
     * El motor se ejecuta POR PERFIL: calificaciones, historial, filtrado
     * colaborativo y logs usan profile_id. Solo se cae a user_id para
     * calificaciones legacy que aún no tienen perfil asignado.
     */
    @Transactional
    public List<RecommendationDto> getRecommendations(Long profileId, String algorithm, int limit) {
        Profile profile = profileRepository.findById(profileId)
                .orElseThrow(() -> new RuntimeException("Perfil no encontrado con ID: " + profileId));
        User user = profile.getUser();
        Long userId = user.getId();

        long profileRatingCount = ratingRepository.countByProfileId(profile.getId());
        log.info("Generando recomendaciones para el perfil ID: {}, el cual tiene {} ratings guardados",
                profile.getId(), profileRatingCount);
        if (profileRatingCount == 0) {
            log.info("El perfil ID: {} no tiene ratings propios; se buscará compatibilidad legacy por cuenta.",
                    profile.getId());
        }

        // Limita el trabajo en memoria sin importar lo que envie el cliente.
        int safeLimit = Math.max(1, Math.min(limit, MAX_RECOMMENDATIONS));

        List<RecommendationDto> recommendations;
        String algo = algorithm != null ? algorithm.toUpperCase() : "DECISION_TREE";

        switch (algo) {
            case "COLLABORATIVE":
                recommendations = getCollaborativeRecommendations(profile.getId(), userId, safeLimit);
                break;
            case "CONTENT":
                recommendations = getContentBasedRecommendations(profile, safeLimit);
                break;
            case "DECISION_TREE":
            default:
                recommendations = evaluateDecisionTree(profile, safeLimit);
                algo = "DECISION_TREE";
                break;
        }

        // Garantiza que el motor nunca devuelva una selección vacía mientras exista catálogo
        recommendations = ensureMinimum(profile, recommendations, safeLimit, algo);

        // Guardar logs con el perfil activo, en transacción independiente:
        // un fallo de auditoría no debe tumbar la respuesta al usuario.
        try {
            recommendationLogService.saveLogs(profile.getId(), recommendations, algo);
        } catch (Exception e) {
            log.warn("No se pudieron guardar los logs de recomendación: {}", e.getMessage());
        }

        return recommendations;
    }

    /**
     * Completa la selección con las películas mejor valoradas que el usuario aún no ha visto.
     * Evita que perfiles con mucho historial (o pools pequeños) reciban respuestas vacías.
     */
    private List<RecommendationDto> ensureMinimum(Profile profile, List<RecommendationDto> current, int limit, String algorithm) {
        LinkedHashMap<Long, RecommendationDto> unique = new LinkedHashMap<>();

        if (current != null) {
            for (RecommendationDto dto : current) {
                if (dto == null || dto.getMovie() == null || dto.getMovie().getId() == null) {
                    continue;
                }
                dto.setAlgorithmUsed(algorithm);
                unique.putIfAbsent(dto.getMovie().getId(), dto);
            }
        }

        if (unique.size() >= limit) {
            return unique.values().stream().limit(limit).collect(Collectors.toList());
        }

        Set<Long> watchedIds = loadWatchedMovieIds(profile);
        User user = profile.getUser();
        boolean minor = user.getAge() != null && user.getAge() < 18;
        Set<String> restrictedGenres = Set.of("Horror", "Thriller", "Crime", "Mystery");

        // Pool acotado y reproducible: solo peliculas con video valido.
        List<Movie> pool = movieRepository
                .findAllWithValidVideo(PageRequest.of(0, MAX_CANDIDATE_POOL,
                        Sort.by(Sort.Direction.DESC, "voteAverage")))
                .getContent();

        for (Movie movie : pool) {
            if (unique.size() >= limit) {
                break;
            }
            if (movie.getId() == null || watchedIds.contains(movie.getId()) || unique.containsKey(movie.getId())) {
                continue;
            }
            if (minor && movie.getGenres() != null
                    && movie.getGenres().stream().anyMatch(g -> restrictedGenres.contains(g.getName()))) {
                continue;
            }

            unique.put(movie.getId(), RecommendationDto.builder()
                    .movie(mapToDto(movie))
                    .score(movie.getVoteAverage() != null ? movie.getVoteAverage() : BigDecimal.valueOf(7.0))
                    .algorithmUsed(algorithm)
                    .reason("Selección editorial: una de las películas mejor valoradas del catálogo que todavía no has visto.")
                    .build());
        }

        return unique.values().stream().limit(limit).collect(Collectors.toList());
    }

    /**
     * 1. FILTRADO COLABORATIVO (Basado en Usuarios con Similitud del Coseno)
     */
    public List<RecommendationDto> getCollaborativeRecommendations(Long targetProfileId, Long targetUserId, int limit) {
        // 1. Obtener las calificaciones del perfil objetivo. Si todavía no tiene
        // calificaciones propias (datos legacy), se usan las de la cuenta.
        Map<Long, Double> targetRatings = new HashMap<>();
        jdbcTemplate.query("SELECT movie_id, rating FROM ratings WHERE profile_id = ?", rs -> {
            targetRatings.put(rs.getLong("movie_id"), rs.getDouble("rating"));
        }, targetProfileId);

        if (targetRatings.isEmpty()) {
            jdbcTemplate.query("SELECT movie_id, rating FROM ratings WHERE user_id = ?", rs -> {
                targetRatings.put(rs.getLong("movie_id"), rs.getDouble("rating"));
            }, targetUserId);
        }

        if (targetRatings.isEmpty()) {
            return List.of();
        }

        // 2. Encontrar otros usuarios que hayan calificado al menos una película en común
        // Obtener calificaciones de otros usuarios
        String inClause = targetRatings.keySet().stream().map(String::valueOf).collect(Collectors.joining(","));
        if (inClause.isBlank()) return List.of();

        Map<Long, Map<Long, Double>> otherUserRatings = new HashMap<>();
        jdbcTemplate.query(
                "SELECT user_id, movie_id, rating FROM ratings WHERE movie_id IN (" + inClause + ") AND user_id <> ?",
                rs -> {
                    long uId = rs.getLong("user_id");
                    long mId = rs.getLong("movie_id");
                    double r = rs.getDouble("rating");
                    otherUserRatings.computeIfAbsent(uId, k -> new HashMap<>()).put(mId, r);
                },
                targetUserId
        );

        // 3. Calcular Similitud de Coseno con cada usuario vecino
        Map<Long, Double> userSimilarities = new HashMap<>();
        for (Map.Entry<Long, Map<Long, Double>> entry : otherUserRatings.entrySet()) {
            Long otherUserId = entry.getKey();
            Map<Long, Double> otherRatings = entry.getValue();

            double similarity = computeCosineSimilarity(targetRatings, otherRatings);
            if (similarity > 0.05) {
                userSimilarities.put(otherUserId, similarity);
            }
        }

        if (userSimilarities.isEmpty()) {
            return List.of();
        }

        // Seleccionar los Top 10 usuarios más similares
        List<Long> topSimilarUsers = userSimilarities.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(10)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        // 4. Buscar películas con calificación >= 4.0 que estos usuarios hayan visto y que targetUser NO haya visto
        String similarUsersIn = topSimilarUsers.stream().map(String::valueOf).collect(Collectors.joining(","));
        Map<Long, Double> candidateScores = new HashMap<>();
        Map<Long, Double> similarityWeights = new HashMap<>();

        jdbcTemplate.query(
                "SELECT user_id, movie_id, rating FROM ratings WHERE user_id IN (" + similarUsersIn + ") AND rating >= 3.5",
                rs -> {
                    long uId = rs.getLong("user_id");
                    long mId = rs.getLong("movie_id");
                    double r = rs.getDouble("rating");

                    // Solo películas no vistas por el usuario objetivo
                    if (!targetRatings.containsKey(mId)) {
                        double sim = userSimilarities.getOrDefault(uId, 0.0);
                        candidateScores.put(mId, candidateScores.getOrDefault(mId, 0.0) + (r * sim));
                        similarityWeights.put(mId, similarityWeights.getOrDefault(mId, 0.0) + sim);
                    }
                }
        );

        // Normalizar score y ordenar
        List<Map.Entry<Long, Double>> ranked = candidateScores.entrySet().stream()
                .map(e -> {
                    double weight = similarityWeights.getOrDefault(e.getKey(), 1.0);
                    double normalized = weight > 0 ? (e.getValue() / weight) : 0;
                    return Map.entry(e.getKey(), normalized);
                })
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(limit)
                .collect(Collectors.toList());

        List<RecommendationDto> result = new ArrayList<>();
        for (Map.Entry<Long, Double> entry : ranked) {
            movieRepository.findById(entry.getKey()).ifPresent(m -> {
                result.add(RecommendationDto.builder()
                        .movie(mapToDto(m))
                        .score(BigDecimal.valueOf(entry.getValue()).setScale(2, RoundingMode.HALF_UP))
                        .algorithmUsed("COLLABORATIVE")
                        .reason("Recomendado por similitud con otros usuarios a quienes les encantó esta película (calificación predicha: " +
                                String.format(Locale.US, "%.1f", entry.getValue()) + "/5).")
                        .build());
            });
        }

        return result;
    }

    private double computeCosineSimilarity(Map<Long, Double> v1, Map<Long, Double> v2) {
        double dotProduct = 0.0;
        double norm1 = 0.0;
        double norm2 = 0.0;

        for (Map.Entry<Long, Double> e : v1.entrySet()) {
            double val1 = e.getValue();
            norm1 += val1 * val1;
            if (v2.containsKey(e.getKey())) {
                double val2 = v2.get(e.getKey());
                dotProduct += val1 * val2;
            }
        }

        for (double val2 : v2.values()) {
            norm2 += val2 * val2;
        }

        if (norm1 == 0 || norm2 == 0) return 0.0;
        return dotProduct / (Math.sqrt(norm1) * Math.sqrt(norm2));
    }

    /**
     * 2. FILTRADO BASADO EN CONTENIDO (Géneros + Vote Average)
     */
    public List<RecommendationDto> getContentBasedRecommendations(Profile profile, int limit) {
        // Obtener las calificaciones del perfil (con fallback a la cuenta para datos legacy)
        List<Rating> userRatings = loadProfileRatings(profile);
        Set<Long> watchedMovieIds = loadWatchedMovieIds(profile);

        // Contar frecuencia de géneros favoritos de las películas bien calificadas
        Map<Genre, Integer> genreCounts = new HashMap<>();
        for (Rating r : userRatings) {
            if (r.getRating().doubleValue() >= 3.5 && r.getMovie().getGenres() != null) {
                for (Genre g : r.getMovie().getGenres()) {
                    genreCounts.put(g, genreCounts.getOrDefault(g, 0) + 1);
                }
            }
        }

        // Si no tiene calificaciones altas, tomar todas las vistas
        if (genreCounts.isEmpty()) {
            for (Rating r : userRatings) {
                if (r.getMovie().getGenres() != null) {
                    for (Genre g : r.getMovie().getGenres()) {
                        genreCounts.put(g, genreCounts.getOrDefault(g, 0) + 1);
                    }
                }
            }
        }

        if (genreCounts.isEmpty()) {
            // Sin géneros aún -> Top películas
            return getTopTrendingRecommendations(profile.getUser(), List.of(), limit,
                    "Filtrado por Contenido: No hay suficientes preferencias registradas; se recomiendan las mejores valoradas.");
        }

        // Tomar los top 2 géneros favoritos
        List<Genre> topGenres = genreCounts.entrySet().stream()
                .sorted(Map.Entry.<Genre, Integer>comparingByValue().reversed())
                .limit(2)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        String genreNames = topGenres.stream().map(Genre::getName).collect(Collectors.joining(", "));

        // Buscar películas que pertenezcan a esos géneros ordenadas por voteAverage
        List<RecommendationDto> recommendations = new ArrayList<>();
        for (Genre genre : topGenres) {
            List<Movie> candidates = movieRepository.findByGenreIdWithValidVideo(genre.getId(),
                    PageRequest.of(0, MAX_CANDIDATE_POOL, Sort.by(Sort.Direction.DESC, "voteAverage"))).getContent();
            for (Movie m : candidates) {
                if (!watchedMovieIds.contains(m.getId()) && recommendations.stream().noneMatch(r -> r.getMovie().getId().equals(m.getId()))) {
                    BigDecimal score = m.getVoteAverage() != null ? m.getVoteAverage() : BigDecimal.valueOf(5.0);
                    recommendations.add(RecommendationDto.builder()
                            .movie(mapToDto(m))
                            .score(score)
                            .algorithmUsed("CONTENT")
                            .reason("Porque te gustan películas del género " + genre.getName() + " (Destacada con " + score + "★).")
                            .build());
                    if (recommendations.size() >= limit) break;
                }
            }
            if (recommendations.size() >= limit) break;
        }

        return recommendations;
    }

    /**
     * 3. ÁRBOL DE DECISIÓN RECURSIVO (Evaluación)
     */
    public List<RecommendationDto> evaluateDecisionTree(Profile profile, int limit) {
        List<Rating> ratingsList = loadProfileRatings(profile);
        Map<Long, BigDecimal> userRatings = ratingsList.stream().collect(Collectors.toMap(r -> r.getMovie().getId(), Rating::getRating, (a, b) -> a));
        List<Movie> watchedMovies = ratingsList.stream().map(Rating::getMovie).collect(Collectors.toList());

        // Identificar géneros preferidos
        Map<Genre, Integer> genreFreq = new HashMap<>();
        for (Movie m : watchedMovies) {
            if (m.getGenres() != null) {
                for (Genre g : m.getGenres()) {
                    genreFreq.put(g, genreFreq.getOrDefault(g, 0) + 1);
                }
            }
        }
        List<Genre> topGenres = genreFreq.entrySet().stream()
                .sorted(Map.Entry.<Genre, Integer>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        return rootDecisionTree.evaluate(profile, profile.getUser(), watchedMovies, userRatings, topGenres, this, limit);
    }

    /**
     * Calificaciones del perfil activo. Si el perfil aún no tiene calificaciones
     * propias se usan las de la cuenta para no dejar sin datos a los registros
     * creados antes de la migración a perfiles.
     */
    private List<Rating> loadProfileRatings(Profile profile) {
        List<Rating> ratings = ratingRepository
                .findByProfileId(profile.getId(), PageRequest.of(0, 100))
                .getContent();
        if (ratings.isEmpty()) {
            ratings = ratingRepository
                    .findByUserId(profile.getUser().getId(), PageRequest.of(0, 100))
                    .getContent();
        }
        return ratings;
    }

    /**
     * Películas ya vistas por el perfil: tanto sus calificaciones como su
     * historial de reproducción (watch_history.profile_id).
     */
    private Set<Long> loadWatchedMovieIds(Profile profile) {
        Set<Long> watchedIds = new HashSet<>();
        for (Rating rating : loadProfileRatings(profile)) {
            if (rating.getMovie() != null && rating.getMovie().getId() != null) {
                watchedIds.add(rating.getMovie().getId());
            }
        }
        try {
            watchHistoryRepository
                    .findByProfileIdOrderByLastWatchedAtDesc(profile.getId(), PageRequest.of(0, 2000))
                    .getContent()
                    .forEach(history -> {
                        if (history.getMovie() != null && history.getMovie().getId() != null) {
                            watchedIds.add(history.getMovie().getId());
                        }
                    });
        } catch (Exception e) {
            log.debug("No se pudo cargar watch_history del perfil {}: {}", profile.getId(), e.getMessage());
        }
        return watchedIds;
    }

    // Auxiliares para el Árbol de Decisión
    public List<RecommendationDto> getTopTrendingRecommendations(User user, List<Movie> watchedMovies, int limit, String reason) {
        Set<Long> watchedIds = watchedMovies != null ? watchedMovies.stream().map(Movie::getId).collect(Collectors.toSet()) : Set.of();
        List<Movie> trending = movieRepository.findAllWithValidVideo(PageRequest.of(0, MAX_CANDIDATE_POOL,
                        Sort.by(Sort.Direction.DESC, "voteAverage"))).getContent().stream()
                .filter(m -> !watchedIds.contains(m.getId()))
                .limit(limit)
                .collect(Collectors.toList());

        return trending.stream().map(m -> RecommendationDto.builder()
                .movie(mapToDto(m))
                .score(m.getVoteAverage() != null ? m.getVoteAverage() : BigDecimal.valueOf(7.0))
                .algorithmUsed("DECISION_TREE")
                .reason(reason)
                .build()
        ).collect(Collectors.toList());
    }

    public List<RecommendationDto> getContentBasedForMinor(User user, List<Movie> watchedMovies, List<Genre> topGenres, int limit, String reason) {
        Set<Long> watchedIds = watchedMovies != null ? watchedMovies.stream().map(Movie::getId).collect(Collectors.toSet()) : Set.of();
        Set<String> restrictedGenres = Set.of("Horror", "Thriller", "Crime", "Mystery");

        List<Movie> candidateMovies = movieRepository
                .findAllWithValidVideo(PageRequest.of(0, MAX_CANDIDATE_POOL))
                .getContent();

        List<Movie> filtered = candidateMovies.stream()
                .filter(m -> !watchedIds.contains(m.getId()))
                .filter(m -> m.getGenres() == null || m.getGenres().stream().noneMatch(g -> restrictedGenres.contains(g.getName())))
                .sorted(Comparator.comparing(Movie::getVoteAverage, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(limit)
                .collect(Collectors.toList());

        return filtered.stream().map(m -> RecommendationDto.builder()
                .movie(mapToDto(m))
                .score(m.getVoteAverage() != null ? m.getVoteAverage() : BigDecimal.valueOf(6.5))
                .algorithmUsed("DECISION_TREE")
                .reason(reason)
                .build()
        ).collect(Collectors.toList());
    }

    private MovieDto mapToDto(Movie movie) {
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
                .genres(movie.getGenres() != null ?
                        movie.getGenres().stream().map(Genre::getName).collect(Collectors.toList()) :
                        List.of())
                .build();
    }
}
