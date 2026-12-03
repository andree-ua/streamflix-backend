package com.streamflix.backend.service;

import com.streamflix.backend.dto.AuthResponse;
import com.streamflix.backend.dto.LoginRequest;
import com.streamflix.backend.dto.LoginResult;
import com.streamflix.backend.dto.RegisterRequest;
import com.streamflix.backend.model.ActivationToken;
import com.streamflix.backend.model.RefreshToken;
import com.streamflix.backend.model.Role;
import com.streamflix.backend.model.Status;
import com.streamflix.backend.model.User;
import com.streamflix.backend.repository.ActivationTokenRepository;
import com.streamflix.backend.repository.RefreshTokenRepository;
import com.streamflix.backend.repository.UserRepository;
import com.streamflix.backend.security.JwtService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class AuthService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private AuthenticationManager authenticationManager;

    @Autowired
    private ActivationTokenRepository activationTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private MailService mailService;

    /**
     * Registro en waitlist: sin contrasena todavia (passwordHash null) y
     * status PENDING. El login rechazara esta cuenta hasta que complete el
     * flujo de setup-password de la Fase 2C.
     */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (userRepository.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException("El email ya está registrado: " + request.getEmail());
        }

        User user = User.builder()
            .name(request.getName())
            .email(request.getEmail())
            .plan(request.getPlan())
            .passwordHash(null)
            .role(Role.CLIENTE)
            .status(Status.PENDING)
            .build();

        user = userRepository.save(user);
        return toResponse(user);
    }

    /**
     * Login: valida credenciales con AuthenticationManager (que a su vez
     * rechaza PENDING/BANNED via UserDetailsServiceImpl), genera access y
     * refresh token, y persiste el refresh en la tabla refresh_tokens.
     */
    @Transactional
    public LoginResult login(LoginRequest request) {
        authenticationManager.authenticate(
            new UsernamePasswordAuthenticationToken(request.getEmail(), request.getPassword())
        );

        User user = userRepository.findByEmail(request.getEmail())
            .orElseThrow(() -> new IllegalStateException("Usuario no encontrado: " + request.getEmail()));

        String accessToken = jwtService.generateAccessToken(user.getEmail());
        String refreshToken = jwtService.generateRefreshToken(user.getEmail());

        // Limpieza oportunista de tokens caducados.
        refreshTokenRepository.deleteByExpiryDateBefore(LocalDateTime.now());

        RefreshToken storedRefreshToken = RefreshToken.builder()
            .token(refreshToken)
            .user(user)
            .expiryDate(LocalDateTime.now().plus(Duration.ofMillis(jwtService.getRefreshExpirationMs())))
            .build();
        refreshTokenRepository.save(storedRefreshToken);

        return new LoginResult(accessToken, refreshToken, toResponse(user));
    }

    /** Revoca el refresh token en BD. Las cookies las limpia el controlador. */
    @Transactional
    public void logout(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            refreshTokenRepository.deleteByToken(refreshToken);
        }
    }

    /**
     * Perfil publico del usuario autenticado (usado por GET /api/auth/me).
     */
    @Transactional(readOnly = true)
    public AuthResponse getUserByEmail(String email) {
        User user = userRepository.findByEmail(email)
            .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado: " + email));
        return toResponse(user);
    }

    /**
     * Listado completo de usuarios para el panel de administracion.
     * Devuelve solo datos publicos (sin passwordHash ni tokens).
     */
    @Transactional(readOnly = true)
    public List<AuthResponse> getAllUsers() {
        return userRepository.findAll(Sort.by(Sort.Direction.ASC, "id"))
            .stream()
            .map(this::toResponse)
            .toList();
    }

    /**
     * Banea a un usuario (soft delete de acceso: status BANNED).
     * Los administradores no pueden banearse entre si desde este endpoint.
     */
    @Transactional
    public AuthResponse banUser(Long userId) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado: " + userId));

        if (user.getRole() == Role.ADMIN) {
            throw new IllegalArgumentException("No se puede banear a un administrador");
        }

        user.setStatus(Status.BANNED);
        return toResponse(userRepository.save(user));
    }

    /**
     * Flujo de aprobacion (solo ADMIN): PENDING -> PENDING_ACTIVATION.
     * Genera un UUID de activacion (24h), lo persiste y envia el correo.
     * Si el usuario ya tenia un token, se reemplaza por uno nuevo.
     */
    @Transactional
    public AuthResponse approveUser(Long userId) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado: " + userId));

        if (user.getStatus() == Status.ACTIVE) {
            throw new IllegalArgumentException("El usuario ya está activo: " + user.getEmail());
        }
        if (user.getStatus() == Status.BANNED) {
            throw new IllegalArgumentException("El usuario está baneado: " + user.getEmail());
        }

        UUID token = UUID.randomUUID();
        LocalDateTime expiryDate = LocalDateTime.now().plusHours(24);

        ActivationToken activationToken = activationTokenRepository.findByUser(user)
            .orElseGet(() -> ActivationToken.builder().user(user).build());
        activationToken.setToken(token);
        activationToken.setExpiryDate(expiryDate);
        activationToken.setUsed(false);

        user.setStatus(Status.PENDING_ACTIVATION);
        userRepository.save(user);
        activationTokenRepository.save(activationToken);

        mailService.sendActivationEmail(user.getEmail(), user.getName(), token.toString());

        return toResponse(user);
    }

    /**
     * Flujo de setup-password: valida el UUID (no usado, no expirado),
     * encripta la contrasena con BCrypt, activa al usuario y marca el token
     * como usado.
     */
    @Transactional
    public void setupPassword(String token, String newPassword) {
        UUID activationUuid;
        try {
            activationUuid = UUID.fromString(token);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Token de activación inválido");
        }

        ActivationToken activationToken = activationTokenRepository.findByToken(activationUuid)
            .orElseThrow(() -> new IllegalArgumentException("Token de activación inválido"));

        if (activationToken.isUsed()) {
            throw new IllegalArgumentException("El token de activación ya fue utilizado");
        }
        if (activationToken.getExpiryDate().isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException("El token de activación ha expirado");
        }

        User user = activationToken.getUser();
        if (user.getStatus() == Status.BANNED) {
            throw new IllegalArgumentException("El usuario está baneado");
        }

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setStatus(Status.ACTIVE);
        userRepository.save(user);

        activationToken.setUsed(true);
        activationTokenRepository.save(activationToken);
    }

    private AuthResponse toResponse(User user) {
        return AuthResponse.builder()
            .id(user.getId())
            .name(user.getName())
            .email(user.getEmail())
            .plan(user.getPlan())
            .role(user.getRole().name())
            .status(user.getStatus().name())
            .build();
    }
}
