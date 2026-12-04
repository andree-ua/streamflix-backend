package com.streamflix.backend.controller;

import com.streamflix.backend.dto.PinRequest;
import com.streamflix.backend.dto.ProfileDto;
import com.streamflix.backend.dto.ProfileRequest;
import com.streamflix.backend.dto.ProfileSessionResponse;
import com.streamflix.backend.security.AuthCookieService;
import com.streamflix.backend.service.ProfileService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Endpoints de perfiles. Todos requieren sesión de cuenta (cookie access_token).
 *
 * El "perfil activo" se acredita con un token temporal adicional
 * (profile_token, HttpOnly) que SOLO se emite tras validar el PIN del perfil.
 */
@RestController
@RequestMapping("/api/profiles")
public class ProfileController {

    @Autowired
    private ProfileService profileService;

    @Autowired
    private AuthCookieService authCookieService;

    @GetMapping
    public ResponseEntity<List<ProfileDto>> list(Authentication authentication) {
        return ResponseEntity.ok(profileService.getProfilesForUser(authentication.getName()));
    }

    @GetMapping("/active")
    public ResponseEntity<ProfileDto> active(
            Authentication authentication,
            @CookieValue(name = AuthCookieService.PROFILE_TOKEN_COOKIE, required = false) String token) {

        ProfileDto profile = profileService.getActiveProfile(authentication.getName(), token);
        if (profile == null) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(profile);
    }

    @PostMapping
    public ResponseEntity<ProfileDto> create(
            Authentication authentication,
            @Valid @RequestBody ProfileRequest request) {

        ProfileDto created = profileService.createProfile(authentication.getName(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{id}")
    public ResponseEntity<ProfileDto> update(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody ProfileRequest request) {

        return ResponseEntity.ok(profileService.updateProfile(authentication.getName(), id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(Authentication authentication, @PathVariable Long id) {
        profileService.deleteProfile(authentication.getName(), id);
        return ResponseEntity.noContent().build();
    }

    /**
     * Valida el PIN con BCrypt y devuelve el token temporal del perfil.
     * También deja el token en una cookie HttpOnly para que el navegador lo
     * reutilice sin guardar credenciales en localStorage.
     */
    @PostMapping("/{id}/verify-pin")
    public ResponseEntity<ProfileSessionResponse> verifyPin(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody PinRequest request) {

        ProfileSessionResponse session =
            profileService.verifyPin(authentication.getName(), id, request.getPin());

        ResponseCookie cookie = authCookieService.createProfileTokenCookie(session.getToken());
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, cookie.toString())
            .body(session);
    }

    /** Activación directa de perfiles SIN PIN. */
    @PostMapping("/{id}/activate")
    public ResponseEntity<ProfileSessionResponse> activate(
            Authentication authentication,
            @PathVariable Long id) {

        ProfileSessionResponse session =
            profileService.activateProfile(authentication.getName(), id);

        ResponseCookie cookie = authCookieService.createProfileTokenCookie(session.getToken());
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, cookie.toString())
            .body(session);
    }

    /** Cambiar de perfil: invalida el token temporal del perfil actual. */
    @PostMapping("/clear")
    public ResponseEntity<Map<String, String>> clear() {
        ResponseCookie cookie = authCookieService.clearProfileTokenCookie();
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, cookie.toString())
            .body(Map.of("message", "Perfil desactivado"));
    }
}
