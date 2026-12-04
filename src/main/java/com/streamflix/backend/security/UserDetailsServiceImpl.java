package com.streamflix.backend.security;

import com.streamflix.backend.model.Status;
import com.streamflix.backend.model.User;
import com.streamflix.backend.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class UserDetailsServiceImpl implements UserDetailsService {

    @Autowired
    private UserRepository userRepository;

    @Override
    @Transactional
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        User user = userRepository.findByEmail(email)
            .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + email));

        // Solo las cuentas ACTIVE y vigentes pueden autenticarse.
        // PENDING (waitlist), PENDING_ACTIVATION, EXPIRED y BANNED quedan bloqueadas.
        if (user.getStatus() != Status.ACTIVE) {
            throw new DisabledException("La cuenta no está activa: " + user.getStatus());
        }

        // Defensa en profundidad: el cron marca EXPIRED cada hora, pero una
        // membresía vencida no debe poder entrar ni en la ventana entre runs.
        if (user.getExpirationDate() != null
                && user.getExpirationDate().isBefore(LocalDateTime.now())) {
            throw new DisabledException("Tu membresía ha expirado");
        }

        return org.springframework.security.core.userdetails.User.builder()
            .username(user.getEmail())
            // Los usuarios en waitlist pueden no tener passwordHash todavía.
            .password(user.getPasswordHash() == null ? "" : user.getPasswordHash())
            .authorities(List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())))
            .build();
    }
}
