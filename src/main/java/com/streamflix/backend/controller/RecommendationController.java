package com.streamflix.backend.controller;

import com.streamflix.backend.dto.RecommendationDto;
import com.streamflix.backend.service.RecommendationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/recommendations")
public class RecommendationController {

    @Autowired
    private RecommendationService recommendationService;

    /**
     * Obtiene recomendaciones personalizadas para un usuario.
     * @param userId ID del usuario
     * @param algorithm Algoritmo a utilizar: "DECISION_TREE" (default), "COLLABORATIVE", "CONTENT"
     * @param limit Cantidad de películas a recomendar (default: 10)
     */
    @GetMapping("/{userId}")
    public ResponseEntity<List<RecommendationDto>> getRecommendations(
            @PathVariable Long userId,
            @RequestParam(required = false, defaultValue = "DECISION_TREE") String algorithm,
            @RequestParam(required = false, defaultValue = "10") int limit) {

        List<RecommendationDto> recommendations = recommendationService.getRecommendations(userId, algorithm, limit);
        return ResponseEntity.ok(recommendations);
    }
}
