package com.streamflix.backend.controller;

import com.streamflix.backend.service.DataSeederService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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
