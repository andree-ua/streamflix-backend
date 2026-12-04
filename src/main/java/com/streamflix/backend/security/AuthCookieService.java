package com.streamflix.backend.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Construye y limpia las cookies de autenticacion.
 *
 * Decisiones del Tech Lead:
 * - HttpOnly (el JavaScript del frontend no puede leer el token).
 * - Secure (solo via HTTPS).
 * - SameSite=None (frontend en Hostinger y backend en Render son dominios
 *   distintos; con SameSite=Strict el navegador no enviaria las cookies).
 *   Al usar SameSite=None, Secure=true es obligatorio.
 *
 * No se usa localStorage en ningun punto.
 */
@Component
public class AuthCookieService {

    public static final String ACCESS_TOKEN_COOKIE = "access_token";
    public static final String REFRESH_TOKEN_COOKIE = "refresh_token";
    public static final String PROFILE_TOKEN_COOKIE = "profile_token";

    private static final String ACCESS_PATH = "/";
    private static final String REFRESH_PATH = "/api/auth";

    private final Duration accessMaxAge;
    private final Duration refreshMaxAge;
    private final Duration profileMaxAge;

    public AuthCookieService(
            @Value("${app.jwt.access-expiration-ms:900000}") long accessExpirationMs,
            @Value("${app.jwt.refresh-expiration-ms:604800000}") long refreshExpirationMs,
            @Value("${app.jwt.profile-expiration-ms:43200000}") long profileExpirationMs) {
        this.accessMaxAge = Duration.ofMillis(accessExpirationMs);
        this.refreshMaxAge = Duration.ofMillis(refreshExpirationMs);
        this.profileMaxAge = Duration.ofMillis(profileExpirationMs);
    }

    public ResponseCookie createAccessTokenCookie(String token) {
        return buildCookie(ACCESS_TOKEN_COOKIE, token, ACCESS_PATH, accessMaxAge);
    }

    public ResponseCookie createRefreshTokenCookie(String token) {
        return buildCookie(REFRESH_TOKEN_COOKIE, token, REFRESH_PATH, refreshMaxAge);
    }

    public ResponseCookie createProfileTokenCookie(String token) {
        return buildCookie(PROFILE_TOKEN_COOKIE, token, ACCESS_PATH, profileMaxAge);
    }

    public ResponseCookie clearAccessTokenCookie() {
        return buildCookie(ACCESS_TOKEN_COOKIE, "", ACCESS_PATH, Duration.ZERO);
    }

    public ResponseCookie clearRefreshTokenCookie() {
        return buildCookie(REFRESH_TOKEN_COOKIE, "", REFRESH_PATH, Duration.ZERO);
    }

    public ResponseCookie clearProfileTokenCookie() {
        return buildCookie(PROFILE_TOKEN_COOKIE, "", ACCESS_PATH, Duration.ZERO);
    }

    public String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private ResponseCookie buildCookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value)
            .httpOnly(true)
            .secure(true)
            .sameSite("None")
            .path(path)
            .maxAge(maxAge)
            .build();
    }
}
