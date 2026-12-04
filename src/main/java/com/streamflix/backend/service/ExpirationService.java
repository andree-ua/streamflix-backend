package com.streamflix.backend.service;

import com.streamflix.backend.model.Status;
import com.streamflix.backend.model.User;
import com.streamflix.backend.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Cron horario de expiración de membresías.
 *
 * Cada hora revisa las cuentas ACTIVE cuya expirationDate ya pasó y las marca
 * como EXPIRED. UserDetailsServiceImpl vuelve a comprobar la fecha en el login
 * para cubrir la ventana entre ejecuciones.
 */
@Service
public class ExpirationService {

    private static final Logger log = LoggerFactory.getLogger(ExpirationService.class);

    @Autowired
    private UserRepository userRepository;

    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void expireMemberships() {
        LocalDateTime now = LocalDateTime.now();
        List<User> expired = userRepository.findByStatusAndExpirationDateBefore(Status.ACTIVE, now);
        if (expired.isEmpty()) {
            return;
        }

        for (User user : expired) {
            user.setStatus(Status.EXPIRED);
        }
        userRepository.saveAll(expired);
        log.info("Membresías expiradas marcadas: {}", expired.size());
    }

    /** Ejecución manual (tests o tareas de mantenimiento). */
    @Transactional
    public int expireMembershipsNow() {
        LocalDateTime now = LocalDateTime.now();
        List<User> expired = userRepository.findByStatusAndExpirationDateBefore(Status.ACTIVE, now);
        for (User user : expired) {
            user.setStatus(Status.EXPIRED);
        }
        userRepository.saveAll(expired);
        return expired.size();
    }
}
