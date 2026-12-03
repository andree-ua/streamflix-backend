package com.streamflix.backend.model;

/**
 * Estados del ciclo de vida de un usuario.
 * PENDING: registrado en la waitlist, pendiente de aprobación.
 * PENDING_ACTIVATION: aprobado, con token de activación enviado por correo.
 * ACTIVE: contraseña configurada y cuenta operativa.
 * BANNED: acceso revocado por un administrador.
 */
public enum Status {
    PENDING,
    PENDING_ACTIVATION,
    ACTIVE,
    BANNED
}
