package com.streamflix.backend.dto;

import com.streamflix.backend.model.Status;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Edición administrativa de una cuenta desde la pestaña "Usuarios".
 * Todos los campos son opcionales: solo se aplica lo que llega.
 */
@Data
public class AdminUserUpdateRequest {
    private String name;
    private String phoneNumber;
    private Status status;
    private LocalDateTime expirationDate;
    private Long planId;
}
