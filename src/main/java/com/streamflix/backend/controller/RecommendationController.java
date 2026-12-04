package com.streamflix.backend.controller;

import com.streamflix.backend.dto.RecommendationDto;
import com.streamflix.backend.service.ProfileService;
import com.streamflix.backend.service.RecommendationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/recommendations")
public class RecommendationController {

    @Autowired
    private RecommendationService recommendationService;

    @Autowired
    private ProfileService profileService;

    /**
     * Recomendaciones del PERFIL activo. Se verifica que el perfil pertenezca
     * a la cuenta autenticada antes de ejecutar el motor.
     *
     * @param profileId ID del perfil (no de la cuenta)
     * @param algorithm DECISION_TREE (default), COLLABORATIVE o CONTENT
     * @param limit cantidad de películas (default 10)
     */
    @GetMapping("/{profileId}")
    public ResponseEntity<List<RecommendationDto>> getRecommendations(
            Authentication authentication,
            @PathVariable Long profileId,
            @RequestParam(required = false, defaultValue = "DECISION_TREE") String algorithm,
            @RequestParam(required = false, defaultValue = "10") int limit) {

        // 403 si el perfil no pertenece a la cuenta autenticada.
        profileService.assertOwnership(authentication.getName(), profileId);

        return ResponseEntity.ok(
            recommendationService.getRecommendations(profileId, algorithm, limit));
    }
}
