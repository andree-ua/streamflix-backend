package com.streamflix.backend.model;

/**
 * Estados del ciclo de vida de un usuario.
 * PENDING: registrado en la waitlist, pendiente de aprobación / pago.
 * PENDING_ACTIVATION: aprobado históricamente, con token de activación pendiente.
 * ACTIVE: contraseña configurada y membresía vigente.
 * EXPIRED: la fecha de expiración ya pasó (marcado por el cron horario).
 * BANNED: acceso revocado por un administrador.
 */
public enum Status {
    PENDING,
    PENDING_ACTIVATION,
    ACTIVE,
    EXPIRED,
    BANNED
}
