package com.streamflix.backend.controller;

import com.streamflix.backend.dto.AuthResponse;
import com.streamflix.backend.dto.ChangePasswordRequest;
import com.streamflix.backend.dto.LoginRequest;
import com.streamflix.backend.dto.LoginResult;
import com.streamflix.backend.dto.RegisterRequest;
import com.streamflix.backend.dto.SetupPasswordRequest;
import com.streamflix.backend.security.AuthCookieService;
import com.streamflix.backend.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @Autowired
    private AuthService authService;

    @Autowired
    private AuthCookieService authCookieService;

    /** 201 Created. Crea el usuario en waitlist con status PENDING. */
    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        AuthResponse response = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * 200 OK. Los tokens viajan SOLO en cookies HttpOnly; el cuerpo lleva
     * unicamente los datos publicos del usuario.
     */
    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        LoginResult result = authService.login(request);

        ResponseCookie accessCookie =
            authCookieService.createAccessTokenCookie(result.accessToken());
        ResponseCookie refreshCookie =
            authCookieService.createRefreshTokenCookie(result.refreshToken());

        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, accessCookie.toString(), refreshCookie.toString())
            .body(result.user());
    }

    /** 200 OK. Revoca el refresh token en BD y borra ambas cookies. */
    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(
            @CookieValue(name = AuthCookieService.REFRESH_TOKEN_COOKIE, required = false)
            String refreshToken) {

        authService.logout(refreshToken);

        ResponseCookie clearedAccess = authCookieService.clearAccessTokenCookie();
        ResponseCookie clearedRefresh = authCookieService.clearRefreshTokenCookie();
        ResponseCookie clearedProfile = authCookieService.clearProfileTokenCookie();

        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE,
                clearedAccess.toString(), clearedRefresh.toString(), clearedProfile.toString())
            .body(Map.of("message", "Sesión cerrada"));
    }

    /**
     * 200 OK. Canjea el UUID recibido por correo y define la contrasena.
     * Endpoint publico: el usuario aun no tiene sesion.
     */
    @PostMapping("/setup-password")
    public ResponseEntity<Map<String, String>> setupPassword(
            @Valid @RequestBody SetupPasswordRequest request) {

        authService.setupPassword(request.getToken(), request.getPassword());
        return ResponseEntity.ok(Map.of("message", "Contraseña configurada correctamente"));
    }

    /**
     * 200 OK. Devuelve el perfil publico del usuario autenticado a partir de la
     * cookie HttpOnly validada por Spring Security. No expone tokens ni hashes.
     */
    @GetMapping("/me")
    public ResponseEntity<AuthResponse> me() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        return ResponseEntity.ok(authService.getUserByEmail(authentication.getName()));
    }

    /**
     * Cambio de contraseña autenticado. Obligatorio si requiresPasswordChange.
     */
    @PostMapping("/change-password")
    public ResponseEntity<AuthResponse> changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            org.springframework.security.core.Authentication authentication) {

        AuthResponse response = authService.changePassword(
            authentication.getName(), request.getCurrentPassword(), request.getNewPassword());
        return ResponseEntity.ok(response);
    }

    @GetMapping("/health")
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("{\"status\":\"Auth service running\"}");
    }
}
