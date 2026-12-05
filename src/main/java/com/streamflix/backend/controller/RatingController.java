package com.streamflix.backend.controller;

import com.streamflix.backend.dto.RatingRequest;
import com.streamflix.backend.dto.RatingResponse;
import com.streamflix.backend.model.Profile;
import com.streamflix.backend.service.ProfileService;
import com.streamflix.backend.service.RatingService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Calificación / "Me gusta" del perfil activo.
 *
 * Requiere autenticación (la regla general de /api/** ya exige CLIENTE o ADMIN)
 * y valida que el profileId pertenezca a la cuenta autenticada.
 */
@RestController
@RequestMapping("/api/movies")
public class RatingController {

    @Autowired
    private RatingService ratingService;

    @Autowired
    private ProfileService profileService;

    @PostMapping("/{id}/rate")
    public ResponseEntity<RatingResponse> rateMovie(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody RatingRequest request) {

        // 403 si el perfil no pertenece a la cuenta autenticada.
        Profile profile = profileService.assertOwnership(
                authentication.getName(), request.getProfileId());

        return ResponseEntity.ok(
                ratingService.rateMovie(profile, id, request.getScore()));
    }
}
