package com.streamflix.backend.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * Servicio central de JWT.
 *
 * Access token: 15 minutos, se usa en la cookie HttpOnly "access_token".
 * Refresh token: 7 dias, se persiste en la tabla refresh_tokens y viaja
 * en la cookie HttpOnly "refresh_token".
 *
 * Ambos tokens llevan el claim "type" para que un refresh token no pueda
 * usarse como access token (y viceversa).
 */
@Component
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);

    static final String CLAIM_TYPE = "type";
    static final String CLAIM_PROFILE_ID = "profileId";
    static final String TYPE_ACCESS = "access";
    static final String TYPE_REFRESH = "refresh";
    static final String TYPE_PROFILE = "profile";

    private final SecretKey signingKey;
    private final long accessExpirationMs;
    private final long refreshExpirationMs;
    private final long profileExpirationMs;

    public JwtService(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.access-expiration-ms:900000}") long accessExpirationMs,
            @Value("${app.jwt.refresh-expiration-ms:604800000}") long refreshExpirationMs,
            @Value("${app.jwt.profile-expiration-ms:43200000}") long profileExpirationMs) {
        // HS256 exige una clave de al menos 256 bits (32 bytes).
        this.signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessExpirationMs = accessExpirationMs;
        this.refreshExpirationMs = refreshExpirationMs;
        this.profileExpirationMs = profileExpirationMs;
    }

    public String generateAccessToken(String email) {
        return buildToken(email, TYPE_ACCESS, accessExpirationMs);
    }

    public String generateRefreshToken(String email) {
        return buildToken(email, TYPE_REFRESH, refreshExpirationMs);
    }

    /**
     * Token TEMPORAL de perfil. Solo acredita que el PIN de ese perfil fue
     * validado; no sustituye al access token de la cuenta.
     */
    public String generateProfileToken(String email, Long profileId) {
        Date now = new Date();
        return Jwts.builder()
            .setSubject(email)
            .claim(CLAIM_TYPE, TYPE_PROFILE)
            .claim(CLAIM_PROFILE_ID, profileId)
            .setIssuedAt(now)
            .setExpiration(new Date(now.getTime() + profileExpirationMs))
            .signWith(signingKey, SignatureAlgorithm.HS256)
            .compact();
    }

    private String buildToken(String subject, String type, long expirationMs) {
        Date now = new Date();
        return Jwts.builder()
            .setSubject(subject)
            .claim(CLAIM_TYPE, type)
            .setIssuedAt(now)
            .setExpiration(new Date(now.getTime() + expirationMs))
            .signWith(signingKey, SignatureAlgorithm.HS256)
            .compact();
    }

    public String extractUsername(String token) {
        return parseClaims(token).getSubject();
    }

    /** Devuelve true solo si el token es valido y es un access token. */
    public boolean isAccessToken(String token) {
        try {
            Claims claims = parseClaims(token);
            return TYPE_ACCESS.equals(claims.get(CLAIM_TYPE, String.class));
        } catch (JwtException | IllegalArgumentException ex) {
            log.debug("Invalid access token: {}", ex.getMessage());
            return false;
        }
    }

    /** Devuelve true solo si el token es válido y es un token de perfil. */
    public boolean isProfileToken(String token) {
        try {
            Claims claims = parseClaims(token);
            return TYPE_PROFILE.equals(claims.get(CLAIM_TYPE, String.class));
        } catch (JwtException | IllegalArgumentException ex) {
            log.debug("Invalid profile token: {}", ex.getMessage());
            return false;
        }
    }

    /** Extrae el profileId del token temporal (null si no es válido). */
    public Long extractProfileId(String token) {
        try {
            Claims claims = parseClaims(token);
            Number value = claims.get(CLAIM_PROFILE_ID, Number.class);
            return value == null ? null : value.longValue();
        } catch (JwtException | IllegalArgumentException ex) {
            return null;
        }
    }

    /** Valida firma y expiracion del token (sin importar su tipo). */
    public boolean validateToken(String token) {
        try {
            parseClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException ex) {
            log.debug("Invalid JWT token: {}", ex.getMessage());
            return false;
        }
    }

    public long getRefreshExpirationMs() {
        return refreshExpirationMs;
    }

    public long getProfileExpirationMs() {
        return profileExpirationMs;
    }

    private Claims parseClaims(String token) {
        return Jwts.parserBuilder()
            .setSigningKey(signingKey)
            .build()
            .parseClaimsJws(token)
            .getBody();
    }
}
