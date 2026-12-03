package com.streamflix.backend.controller;

import com.streamflix.backend.dto.AuthResponse;
import com.streamflix.backend.dto.MovieDto;
import com.streamflix.backend.service.AuthService;
import com.streamflix.backend.service.DataSeederService;
import com.streamflix.backend.service.MovieService;
import com.streamflix.backend.service.TrendingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    @Autowired
    private DataSeederService dataSeederService;

    @Autowired
    private com.streamflix.backend.service.ImageFixService imageFixService;

    @Autowired
    private com.streamflix.backend.service.VideoCatalogImportService videoCatalogImportService;

    @Autowired
    private AuthService authService;

    @Autowired
    private MovieService movieService;

    @Autowired
    private TrendingService trendingService;

    /**
     * Lista todos los usuarios (PENDING, PENDING_ACTIVATION, ACTIVE y BANNED)
     * con datos publicos, sin hashes ni tokens.
     */
    @GetMapping("/users")
    public ResponseEntity<List<AuthResponse>> getAllUsers() {
        return ResponseEntity.ok(authService.getAllUsers());
    }

    /**
     * Banea a un usuario (status BANNED). Solo accesible para ADMIN.
     */
    @DeleteMapping("/users/{id}")
    public ResponseEntity<AuthResponse> banUser(@PathVariable Long id) {
        return ResponseEntity.ok(authService.banUser(id));
    }

    /**
     * Listado completo de peliculas para el panel de administracion.
     * Incluye las ocultas para poder auditarlas.
     */
    @GetMapping("/movies")
    public ResponseEntity<List<MovieDto>> getAllMovies() {
        return ResponseEntity.ok(movieService.getAllMoviesForAdmin());
    }

    /**
     * Soft delete de una pelicula: isHidden = true. La fila se conserva.
     */
    @PutMapping("/movies/{id}/hide")
    public ResponseEntity<MovieDto> hideMovie(@PathVariable Long id) {
        MovieDto hidden = movieService.hideMovie(id);
        trendingService.invalidateCache();
        return ResponseEntity.ok(hidden);
    }

    /**
     * Aprueba a un usuario PENDING: cambia su status a PENDING_ACTIVATION,
     * genera un token UUID de 24h y le envia el correo de activacion.
     * Solo accesible para ADMIN (ver SecurityConfig).
     */
    @PutMapping("/approve/{userId}")
    public ResponseEntity<AuthResponse> approveUser(@PathVariable Long userId) {
        return ResponseEntity.ok(authService.approveUser(userId));
    }

    /**
     * Importa las 91 URLs del catálogo (data/video_url_review.csv) a la tabla
     * movies. Busca cada título en TMDB y, si existe, inserta la ficha; si ya
     * existe, sólo actualiza video_url. Idempotente.
     *
     * @param dryRun true para previsualizar las coincidencias sin escribir.
     */
    @PostMapping("/import-videos")
    public ResponseEntity<Map<String, Object>> importVideos(
            @RequestParam(defaultValue = "false") boolean dryRun) {
        Map<String, Object> result = videoCatalogImportService.importCatalog(dryRun);
        return ResponseEntity.ok(result);
    }

    /**
     * Endpoint para consultar TMDB en vivo y reparar los poster_path y backdrop_path desactualizados.
     */
    @PostMapping("/fix-images")
    public ResponseEntity<Map<String, Object>> fixImages(
            @RequestParam(defaultValue = "100") int limit) {
        Map<String, Object> result = imageFixService.fixImages(limit);
        return ResponseEntity.ok(result);
    }

    /**
     * Endpoint para ejecutar el seeding de datos CSV de forma controlada y segura.
     * @param maxMovies Límite opcional de películas a procesar (0 = todas las del CSV, por defecto 5000 para rapidez)
     * @param maxRatings Límite opcional de ratings a procesar (0 = todos los del CSV, por defecto 20000)
     */
    @PostMapping("/seed")
    public ResponseEntity<Map<String, Object>> seedData(
            @RequestParam(defaultValue = "5000") int maxMovies,
            @RequestParam(defaultValue = "20000") int maxRatings) {

        Map<String, Object> result = dataSeederService.seedAll(maxMovies, maxRatings);
        return ResponseEntity.ok(result);
    }
}
