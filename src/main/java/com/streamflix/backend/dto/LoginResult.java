package com.streamflix.backend.dto;

/**
 * Resultado interno del login: los tokens viajan en cookies HttpOnly,
 * nunca en el cuerpo de la respuesta ni en localStorage.
 */
public record LoginResult(String accessToken, String refreshToken, AuthResponse user) {
}
