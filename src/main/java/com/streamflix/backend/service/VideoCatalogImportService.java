package com.streamflix.backend.service;

import com.streamflix.backend.model.Genre;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.repository.GenreRepository;
import com.streamflix.backend.repository.MovieRepository;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Importa el catálogo de URLs de Bunny.net a la tabla {@code movies}.
 *
 * <p>Para cada título del catálogo:
 * <ol>
 *   <li>Busca la película en TMDB (primero en es-MX y luego en en-US).</li>
 *   <li>Si ya existe en la base de datos (mismo tmdb_id o mismo título/año),
 *       sólo actualiza {@code video_url}.</li>
 *   <li>Si no existe, inserta la ficha completa de TMDB con la URL del CDN.</li>
 * </ol>
 *
 * <p>El proceso es idempotente: puede ejecutarse varias veces sin duplicar
 * películas. Soporta modo {@code dryRun} para revisar las coincidencias antes
 * de escribir en la base de datos.
 */
@Service
public class VideoCatalogImportService {

    private static final Logger log = LoggerFactory.getLogger(VideoCatalogImportService.class);

    private static final String REVIEW_CSV = "video_url_review.csv";
    private static final String NORMALIZED_TXT = "video_urls_normalized.txt";

    private static final Set<String> STOPWORDS = Set.of(
            "the", "and", "of", "a", "an", "to", "in", "on", "for", "with",
            "el", "la", "los", "las", "de", "del", "y", "un", "una", "en",
            "al", "por", "para", "tu", "su", "vol", "parte", "part"
    );

    /**
     * Títulos que en TMDB no se resuelven bien con el nombre extraído del
     * archivo (traducciones locales, sagas o remakes ambiguos). La búsqueda
     * sigue siendo contra la API de TMDB; sólo se ajusta el texto/año.
     */
    private static final Map<String, Override> QUERY_OVERRIDES = Map.ofEntries(
            Map.entry("tornado", new Override("Tornados", 2024)),
            Map.entry("gladiators", new Override("Gladiador II", 2024)),
            Map.entry("guardianes de la galaxia vol", new Override("Guardianes de la Galaxia Vol. 3", 2023)),
            Map.entry("origen", new Override("El Origen", 2010)),
            Map.entry("marte the martian", new Override("The Martian", 2015)),
            Map.entry("the equalizer el protector", new Override("El Justiciero", 2014)),
            Map.entry("rompe ralph", new Override("Ralph, el demoledor", 2012)),
            Map.entry("dune", new Override("Dune", 2021)),
            Map.entry("el caballero oscuro la leyenda renace", new Override("Batman: El caballero de la noche asciende", 2012)),
            Map.entry("the avengers endgame", new Override("Avengers: Endgame", 2019)),
            Map.entry("los vengadores infinity war", new Override("Avengers: Infinity War", 2018)),
            Map.entry("big hero 6", new Override("Grandes héroes", 2014)),
            Map.entry("how to train your dragon homecoming", new Override("Cómo Entrenar a tu Dragón: Regreso a Casa", 2019)),
            Map.entry("black panther", new Override("Pantera Negra", 2018)),
            Map.entry("la sirenita", new Override("La sirenita", 2023)),
            Map.entry("el reino del planeta de los simios", new Override("El planeta de los simios: Nuevo reino", 2024)),
            Map.entry("intensa mente", new Override("Intensa-Mente", 2015)),
            Map.entry("barbie", new Override("Barbie", 2023)),
            Map.entry("super mario bros la pelicula", new Override("Super Mario Bros. La Película", 2023)),
            Map.entry("the batman", new Override("The Batman", 2022)),
            Map.entry("gravedad", new Override("Gravedad", 2013)),
            Map.entry("harry potter y las reliquias de la muerte",
                    new Override("Harry Potter y las Reliquias de la Muerte: Parte 2", 2011))
    );

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private GenreRepository genreRepository;

    @Autowired
    private TmdbService tmdbService;

    private record Override(String query, Integer year) {}

    private record CatalogEntry(int line, String title, List<String> variants, String url) {}

    private record Candidate(TmdbService.TmdbMovie movie, boolean exact) {}

    private record MatchResult(TmdbService.TmdbMovie movie, String query) {}

    public Map<String, Object> importCatalog(boolean dryRun) {
        long start = System.currentTimeMillis();

        List<CatalogEntry> catalog = readCatalog();
        if (catalog.isEmpty()) {
            throw new IllegalStateException(
                    "No se encontró " + REVIEW_CSV + " ni " + NORMALIZED_TXT + " en la carpeta data/");
        }

        // Varias URLs pueden apuntar a la misma película: se conserva la de
        // mejor calidad y se descartan las demás.
        Map<String, CatalogEntry> unique = new LinkedHashMap<>();
        int duplicatesSkipped = 0;
        for (CatalogEntry entry : catalog) {
            String key = normalize(entry.title());
            if (key.isBlank()) {
                continue;
            }
            CatalogEntry current = unique.get(key);
            if (current == null) {
                unique.put(key, entry);
            } else {
                duplicatesSkipped++;
                if (urlQuality(entry.url()) > urlQuality(current.url())) {
                    unique.put(key, entry);
                }
            }
        }

        Map<Integer, Movie> byTmdbId = new HashMap<>();
        Map<String, List<Movie>> byTitle = new HashMap<>();
        for (Movie movie : movieRepository.findAll()) {
            if (movie.getTmdbId() != null) {
                byTmdbId.put(movie.getTmdbId(), movie);
            }
            if (movie.getTitle() != null) {
                byTitle.computeIfAbsent(matchKey(movie.getTitle()), k -> new ArrayList<>()).add(movie);
            }
        }

        Map<Integer, Genre> genreCache = new HashMap<>();
        for (Genre genre : genreRepository.findAll()) {
            if (genre.getTmdbId() != null) {
                genreCache.put(genre.getTmdbId(), genre);
            }
        }
        Map<Integer, String> genreNames = tmdbService.getGenreNames();

        List<Map<String, Object>> inserted = new ArrayList<>();
        List<Map<String, Object>> updated = new ArrayList<>();
        List<Map<String, Object>> notFound = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        Set<Integer> plannedTmdbIds = new HashSet<>();

        for (CatalogEntry entry : unique.values()) {
            try {
                MatchResult match = findBestMatch(entry);
                if (match == null) {
                    notFound.add(detail(
                            "line", entry.line(),
                            "title", entry.title(),
                            "videoUrl", entry.url(),
                            "reason", "Sin resultados en TMDB"
                    ));
                    log.warn("Sin coincidencia TMDB para '{}' (línea {})", entry.title(), entry.line());
                    continue;
                }

                TmdbService.TmdbMovie source = tmdbService.getMovieDetails(match.movie().tmdbId());
                if (source == null) {
                    source = match.movie();
                }

                Movie existing = byTmdbId.get(source.tmdbId());
                if (existing == null) {
                    existing = findSameTitleAndYear(byTitle, source);
                }

                if (existing != null) {
                    if (!dryRun) {
                        existing.setVideoUrl(entry.url());
                        movieRepository.save(existing);
                    }
                    updated.add(detail(
                            "movieId", existing.getId(),
                            "tmdbId", source.tmdbId(),
                            "title", existing.getTitle() != null ? existing.getTitle() : source.title(),
                            "releaseDate", stringify(existing.getReleaseDate()),
                            "query", match.query(),
                            "videoUrl", entry.url()
                    ));
                } else if (plannedTmdbIds.contains(source.tmdbId())) {
                    duplicatesSkipped++;
                } else {
                    plannedTmdbIds.add(source.tmdbId());
                    if (!dryRun) {
                        Movie movie = buildMovie(source, entry.url(), genreCache, genreNames);
                        movieRepository.save(movie);
                        byTmdbId.put(source.tmdbId(), movie);
                    }
                    inserted.add(detail(
                            "tmdbId", source.tmdbId(),
                            "title", source.title(),
                            "releaseDate", source.releaseDate(),
                            "query", match.query(),
                            "videoUrl", entry.url()
                    ));
                }
            } catch (Exception e) {
                failed.add(detail(
                        "line", entry.line(),
                        "title", entry.title(),
                        "videoUrl", entry.url(),
                        "error", e.getMessage()
                ));
                log.warn("Error importando '{}': {}", entry.title(), e.getMessage());
            }
        }

        long elapsed = System.currentTimeMillis() - start;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "SUCCESS");
        result.put("dryRun", dryRun);
        result.put("urlsTotal", catalog.size());
        result.put("uniqueTitles", unique.size());
        result.put("duplicatesSkipped", duplicatesSkipped);
        result.put("insertedCount", inserted.size());
        result.put("updatedCount", updated.size());
        result.put("notFoundCount", notFound.size());
        result.put("failedCount", failed.size());
        result.put("elapsedSeconds", elapsed / 1000.0);
        result.put("inserted", inserted);
        result.put("updated", updated);
        result.put("notFound", notFound);
        result.put("failed", failed);

        log.info("Importación de catálogo finalizada (dryRun={}): {} insertadas, {} actualizadas, {} sin TMDB, {} fallidas en {}s",
                dryRun, inserted.size(), updated.size(), notFound.size(), failed.size(), elapsed / 1000.0);
        return result;
    }

    // ---------------------------------------------------------------------
    // Lectura del catálogo
    // ---------------------------------------------------------------------

    private List<CatalogEntry> readCatalog() {
        File reviewFile = resolveDataFile(REVIEW_CSV);
        if (reviewFile.exists()) {
            try {
                String text = Files.readString(reviewFile.toPath(), StandardCharsets.UTF_8);
                if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
                    text = text.substring(1);
                }
                CSVFormat format = CSVFormat.DEFAULT.builder()
                        .setHeader()
                        .setSkipHeaderRecord(true)
                        .setIgnoreHeaderCase(true)
                        .setTrim(true)
                        .build();

                List<CatalogEntry> entries = new ArrayList<>();
                try (CSVParser parser = CSVParser.parse(text, format)) {
                    for (CSVRecord record : parser) {
                        String url = value(record, "url_nueva");
                        String extracted = value(record, "nombre_extraido");
                        if (url == null || url.isBlank() || extracted == null || extracted.isBlank()) {
                            continue;
                        }
                        List<String> variants = Arrays.stream(extracted.split("\\s*\\|\\s*"))
                                .map(String::trim)
                                .filter(v -> !v.isBlank())
                                .distinct()
                                .collect(Collectors.toList());
                        if (variants.isEmpty()) {
                            continue;
                        }
                        int line = 0;
                        try {
                            line = Integer.parseInt(value(record, "linea"));
                        } catch (Exception ignored) {
                            // La línea es sólo informativa.
                        }
                        entries.add(new CatalogEntry(line, variants.get(0), variants, url.trim()));
                    }
                }
                log.info("Catálogo leído desde {} ({} filas)", reviewFile.getAbsolutePath(), entries.size());
                return entries;
            } catch (Exception e) {
                log.warn("No se pudo leer {}: {}", reviewFile.getAbsolutePath(), e.getMessage());
            }
        }

        File normalizedFile = resolveDataFile(NORMALIZED_TXT);
        if (!normalizedFile.exists()) {
            return List.of();
        }
        try {
            List<CatalogEntry> entries = new ArrayList<>();
            List<String> lines = Files.readAllLines(normalizedFile.toPath(), StandardCharsets.UTF_8);
            int lineNumber = 0;
            for (String line : lines) {
                String url = line.trim();
                if (url.isEmpty() || !url.startsWith("http")) {
                    continue;
                }
                lineNumber++;
                String title = titleFromUrl(url);
                if (!title.isBlank()) {
                    entries.add(new CatalogEntry(lineNumber, title, List.of(title), url));
                }
            }
            log.info("Catálogo leído desde {} ({} filas)", normalizedFile.getAbsolutePath(), entries.size());
            return entries;
        } catch (Exception e) {
            log.warn("No se pudo leer {}: {}", normalizedFile.getAbsolutePath(), e.getMessage());
            return List.of();
        }
    }

    private File resolveDataFile(String filename) {
        String[] potentialPaths = {
                "../data/" + filename,
                "data/" + filename,
                "../../data/" + filename,
                "c:/Proyectos/StreamFlix/data/" + filename
        };
        for (String path : potentialPaths) {
            File file = new File(path);
            if (file.exists()) {
                return file;
            }
        }
        return new File("../data/" + filename);
    }

    private String value(CSVRecord record, String column) {
        try {
            return record.isSet(column) ? record.get(column) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String titleFromUrl(String url) {
        try {
            String path = URI.create(url).getPath();
            String filename = URLDecoder.decode(path.substring(path.lastIndexOf('/') + 1), StandardCharsets.UTF_8);
            String base = filename
                    .replaceAll("(?i)\\.(mp4|mkv|avi|mov|webm|m4v)$", "")
                    .replaceAll("\\[[^\\]]*\\]|\\{[^}]*\\}", " ")
                    .replace('_', ' ')
                    .replace('\u2013', '-')
                    .replace('\u2014', '-');

            String[] noise = {
                    "\\b(?:2160p|1080p|720p|480p|4k|uhd|full\\s*hd|hd)\\b",
                    "\\b(?:sub\\s*lat|subtitulado|sub|lat|cast|castellano|espanol|español|audio\\s*latino)\\b",
                    "\\b\\d+(?:[.,]\\d+)?\\s*(?:gb|mb|gib|mib)\\b",
                    "\\b(?:blu-?ray|brrip|bdrip|web-?dl|webrip|hdtv|dvdrip|x264|x265|h\\.?264|h\\.?265|hevc|avc|aac|ac3|dts)\\b",
                    "\\b(?:parte|part)\\s*\\d+\\b",
                    "\\b(?:disco|cd)\\s*\\d+\\b"
            };
            for (String pattern : noise) {
                base = base.replaceAll("(?i)" + pattern, " ");
            }
            base = base.replaceAll("(?:\\s*-\\s*){2,}", " - ");
            base = base.replaceAll("(?:\\s*-\\s*\\d+)+\\s*$", " ");
            return base.replaceAll("\\s+", " ").trim().replaceAll("^[\\-_.:]+|[\\-_.:]+$", "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    private int urlQuality(String url) {
        String path = url == null ? "" : url.toLowerCase(Locale.ROOT);
        int score = 0;
        if (path.contains("/movie/")) {
            score += 100;
        }
        if (path.contains("1080p")) {
            score += 50;
        } else if (path.contains("720p")) {
            score += 30;
        } else if (path.matches(".*\\bhd\\b.*")) {
            score += 10;
        }
        if (!path.matches(".*(?:parte|part)[ _-]?\\d+.*")
                && !path.matches(".*-\\s*1\\.(?:mp4|mkv)$")) {
            score += 15;
        }
        if (path.endsWith(".mp4")) {
            score += 5;
        }
        return score;
    }

    // ---------------------------------------------------------------------
    // Resolución en TMDB
    // ---------------------------------------------------------------------

    private MatchResult findBestMatch(CatalogEntry entry) {
        Override override = QUERY_OVERRIDES.get(normalize(entry.title()));

        LinkedHashSet<String> queries = new LinkedHashSet<>();
        if (override != null && override.query() != null && !override.query().isBlank()) {
            queries.add(override.query());
        }
        queries.addAll(entry.variants());

        List<String> titlesToMatch = new ArrayList<>(queries);
        Integer year = override != null ? override.year() : null;

        MatchResult fallback = null;
        for (String query : queries) {
            if (query == null || query.isBlank()) {
                continue;
            }

            List<TmdbService.TmdbMovie> results = tmdbService.searchMovies(query, year);
            if (results.isEmpty()) {
                results = tmdbService.searchMovies(query, year, "en-US");
            }
            if (results.isEmpty()) {
                continue;
            }

            Candidate candidate = pickBest(titlesToMatch, query, results);
            if (candidate != null) {
                MatchResult result = new MatchResult(candidate.movie(), query);
                if (candidate.exact()) {
                    return result;
                }
                if (fallback == null) {
                    fallback = result;
                }
            }
        }
        return fallback;
    }

    private Candidate pickBest(List<String> titles, String currentQuery, List<TmdbService.TmdbMovie> results) {
        List<TmdbService.TmdbMovie> exact = results.stream()
                .filter(movie -> titles.stream().anyMatch(title -> sameTitle(title, movie)))
                .collect(Collectors.toList());

        if (!exact.isEmpty()) {
            double maxPopularity = exact.stream().mapToDouble(this::popularity).max().orElse(0);
            double threshold = Math.max(0.5, maxPopularity * 0.2);
            List<TmdbService.TmdbMovie> pool = exact.stream()
                    .filter(movie -> popularity(movie) >= threshold)
                    .collect(Collectors.toList());
            if (pool.isEmpty()) {
                pool = exact;
            }
            pool.sort(Comparator
                    .comparing((TmdbService.TmdbMovie movie) -> movie.releaseDate() == null ? "" : movie.releaseDate())
                    .reversed()
                    .thenComparing(Comparator.comparingDouble(this::popularity).reversed()));
            return new Candidate(pool.get(0), true);
        }

        Set<String> queryTokens = tokens(currentQuery);
        List<TmdbService.TmdbMovie> relevant = results.stream()
                .filter(movie -> relevance(queryTokens, movie) >= 0.5)
                .sorted(Comparator.comparingDouble(this::popularity).reversed()
                        .thenComparing(Comparator.comparing(
                                (TmdbService.TmdbMovie movie) ->
                                        movie.releaseDate() == null ? "" : movie.releaseDate()).reversed()))
                .collect(Collectors.toList());

        if (relevant.isEmpty()) {
            relevant = results.stream()
                    .sorted(Comparator.comparingDouble(this::popularity).reversed())
                    .collect(Collectors.toList());
        }
        return relevant.isEmpty() ? null : new Candidate(relevant.get(0), false);
    }

    private boolean sameTitle(String title, TmdbService.TmdbMovie movie) {
        return matchesForms(title, movie.title()) || matchesForms(title, movie.originalTitle());
    }

    private boolean matchesForms(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        String leftKey = matchKey(left);
        String rightKey = matchKey(right);
        if (!leftKey.isBlank() && leftKey.equals(rightKey)) {
            return true;
        }
        String leftSquash = leftKey.replace(" ", "");
        String rightSquash = rightKey.replace(" ", "");
        return leftSquash.length() >= 5 && leftSquash.equals(rightSquash);
    }

    private double relevance(Set<String> queryTokens, TmdbService.TmdbMovie movie) {
        if (queryTokens.isEmpty()) {
            return 0;
        }
        Set<String> movieTokens = tokens(movie.title() + " " + movie.originalTitle());
        long matches = queryTokens.stream().filter(movieTokens::contains).count();
        return matches / (double) queryTokens.size();
    }

    private Set<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(normalize(text).split(" "))
                .filter(token -> token.length() > 1 && !STOPWORDS.contains(token))
                .collect(Collectors.toSet());
    }

    private double popularity(TmdbService.TmdbMovie movie) {
        return movie.popularity() == null ? 0 : movie.popularity();
    }

    // ---------------------------------------------------------------------
    // Persistencia
    // ---------------------------------------------------------------------

    private Movie findSameTitleAndYear(Map<String, List<Movie>> byTitle, TmdbService.TmdbMovie source) {
        LocalDate releaseDate = parseDate(source.releaseDate());
        if (releaseDate == null) {
            return null;
        }
        for (String title : List.of(source.title(), source.originalTitle())) {
            if (title == null) {
                continue;
            }
            for (Movie movie : byTitle.getOrDefault(matchKey(title), List.of())) {
                if (movie.getReleaseDate() != null
                        && movie.getReleaseDate().getYear() == releaseDate.getYear()) {
                    return movie;
                }
            }
        }
        return null;
    }

    private Movie buildMovie(TmdbService.TmdbMovie source, String videoUrl,
                             Map<Integer, Genre> genreCache, Map<Integer, String> genreNames) {
        Movie movie = Movie.builder()
                .tmdbId(source.tmdbId())
                .title(source.title())
                .overview(emptyToNull(source.overview()))
                .releaseDate(parseDate(source.releaseDate()))
                .posterPath(emptyToNull(source.posterPath()))
                .backdropPath(emptyToNull(source.backdropPath()))
                .runtime(source.runtime())
                .voteAverage(toVoteAverage(source.voteAverage()))
                .videoUrl(videoUrl)
                .genres(resolveGenres(source.genreIds(), genreCache, genreNames))
                .build();
        return movie;
    }

    private Set<Genre> resolveGenres(List<Integer> genreIds, Map<Integer, Genre> genreCache,
                                     Map<Integer, String> genreNames) {
        Set<Genre> genres = new HashSet<>();
        if (genreIds == null) {
            return genres;
        }
        for (Integer tmdbId : genreIds) {
            if (tmdbId == null) {
                continue;
            }
            Genre genre = genreCache.get(tmdbId);
            if (genre == null) {
                String name = genreNames.get(tmdbId);
                if (name == null || name.isBlank()) {
                    continue;
                }
                genre = genreRepository.save(Genre.builder().tmdbId(tmdbId).name(name).build());
                genreCache.put(tmdbId, genre);
            }
            genres.add(genre);
        }
        return genres;
    }

    private BigDecimal toVoteAverage(Double value) {
        if (value == null) {
            return null;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------------
    // Utilidades de texto
    // ---------------------------------------------------------------------

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String text = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replace("&", " and ")
                .replaceAll("[^a-z0-9]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return text;
    }

    /** Clave de comparación que ignora artículos iniciales (el/la/the/...). */
    private static String matchKey(String value) {
        String text = normalize(value);
        return text.replaceFirst("^(el|la|los|las|the|a|an) ", "");
    }

    private Map<String, Object> detail(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return map;
    }

    private String emptyToNull(String value) {
        return value == null || value.isBlank() || "null".equals(value) ? null : value;
    }

    private String stringify(LocalDate date) {
        return date == null ? null : date.toString();
    }
}
