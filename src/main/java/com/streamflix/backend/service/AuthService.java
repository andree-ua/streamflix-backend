package com.streamflix.backend.service;

import com.streamflix.backend.dto.AdminUserResponse;
import com.streamflix.backend.dto.AdminUserUpdateRequest;
import com.streamflix.backend.dto.ApproveUserResponse;
import com.streamflix.backend.dto.AuthResponse;
import com.streamflix.backend.dto.LoginRequest;
import com.streamflix.backend.dto.LoginResult;
import com.streamflix.backend.dto.RegisterRequest;
import com.streamflix.backend.model.ActivationToken;
import com.streamflix.backend.model.Plan;
import com.streamflix.backend.model.RefreshToken;
import com.streamflix.backend.model.Role;
import com.streamflix.backend.model.Status;
import com.streamflix.backend.model.User;
import com.streamflix.backend.repository.ActivationTokenRepository;
import com.streamflix.backend.repository.RefreshTokenRepository;
import com.streamflix.backend.repository.UserRepository;
import com.streamflix.backend.security.JwtService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String TEMP_PASSWORD_ALPHABET =
        "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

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

    @Autowired
    private PlanService planService;

    @Autowired
    private ProfileService profileService;

    /**
     * Registro en waitlist con voucher de Yape/Plin.
     * La cuenta queda PENDING hasta la aprobación del Admin.
     */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String email = normalizeEmail(request.getEmail());
        if (userRepository.existsByEmail(email)) {
            throw new IllegalArgumentException("El email ya está registrado: " + email);
        }

        if (request.getVoucherUrl() != null && request.getVoucherUrl().length() > 4_000_000) {
            throw new IllegalArgumentException("El voucher es demasiado grande (máximo ~3 MB)");
        }

        Plan plan = planService.resolvePlan(request.getPlanId(), request.getPlan());

        User user = User.builder()
            .name(request.getName() == null ? null : request.getName().trim())
            .email(email)
            .phoneNumber(request.getPhoneNumber() == null ? null : request.getPhoneNumber().trim())
            .plan(plan)
            .paymentMethod(normalizePaymentMethod(request.getPaymentMethod()))
            .voucherUrl(request.getVoucherUrl())
            .passwordHash(null)
            .role(Role.CLIENTE)
            .status(Status.PENDING)
            .requiresPasswordChange(true)
            .build();

        user = userRepository.save(user);
        return toResponse(user);
    }

    /**
     * Login: valida credenciales con AuthenticationManager (que rechaza
     * PENDING/EXPIRED/BANNED via UserDetailsServiceImpl), genera access y
     * refresh token, y persiste el refresh en la tabla refresh_tokens.
     */
    @Transactional
    public LoginResult login(LoginRequest request) {
        String email = normalizeEmail(request.getEmail());

        authenticationManager.authenticate(
            new UsernamePasswordAuthenticationToken(email, request.getPassword())
        );

        User user = userRepository.findByEmail(email)
            .orElseThrow(() -> new IllegalStateException("Usuario no encontrado: " + email));

        String accessToken = jwtService.generateAccessToken(user.getEmail());
        String refreshToken = jwtService.generateRefreshToken(user.getEmail());

        refreshTokenRepository.deleteByExpiryDateBefore(LocalDateTime.now());

        RefreshToken storedRefreshToken = RefreshToken.builder()
            .token(refreshToken)
            .user(user)
            .expiryDate(LocalDateTime.now().plus(Duration.ofMillis(jwtService.getRefreshExpirationMs())))
            .build();
        refreshTokenRepository.save(storedRefreshToken);

        return new LoginResult(accessToken, refreshToken, toResponse(user));
    }

    @Transactional
    public void logout(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            refreshTokenRepository.deleteByToken(refreshToken);
        }
    }

    @Transactional(readOnly = true)
    public AuthResponse getUserByEmail(String email) {
        User user = findByEmail(email);
        return toResponse(user);
    }

    /** Listado completo de cuentas para el AdminDashboard. */
    @Transactional(readOnly = true)
    public List<AdminUserResponse> getAllUsers() {
        return userRepository.findAll(Sort.by(Sort.Direction.ASC, "id"))
            .stream()
            .map(this::toAdminResponse)
            .toList();
    }

    /**
     * Devuelve únicamente el voucher de una cuenta. El listado general no lo
     * incluye para no serializar imágenes Base64 gigantes.
     */
    @Transactional(readOnly = true)
    public String getUserVoucherUrl(Long userId) {
        return findById(userId).getVoucherUrl();
    }

    @Transactional
    public AdminUserResponse banUser(Long userId) {
        User user = findById(userId);
        if (user.getRole() == Role.ADMIN) {
            throw new IllegalArgumentException("No se puede banear a un administrador");
        }
        user.setStatus(Status.BANNED);
        return toAdminResponse(userRepository.save(user));
    }

    /**
     * Aprobación (solo ADMIN):
     *  - Genera una contraseña temporal (BCrypt en BD).
     *  - Activa la cuenta y marca requiresPasswordChange = true.
     *  - Calcula expirationDate = ahora + durationInDays del plan.
     *  - Crea el perfil principal si la cuenta aún no tiene perfiles.
     *  - Devuelve la contraseña temporal en claro UNA sola vez.
     */
    @Transactional
    public ApproveUserResponse approveUser(Long userId) {
        User user = findById(userId);

        if (user.getStatus() == Status.BANNED) {
            throw new IllegalArgumentException("El usuario está baneado: " + user.getEmail());
        }

        Plan plan = user.getPlan() != null ? user.getPlan() : planService.findDefaultPlan();
        int days = plan.getDurationInDays() != null ? plan.getDurationInDays() : 30;
        String temporaryPassword = generateTemporaryPassword();

        user.setPlan(plan);
        user.setPasswordHash(passwordEncoder.encode(temporaryPassword));
        user.setStatus(Status.ACTIVE);
        user.setRequiresPasswordChange(true);
        user.setExpirationDate(LocalDateTime.now().plusDays(days));
        user = userRepository.save(user);

        // Relación 1 -> N: toda cuenta aprobada arranca con su perfil principal.
        profileService.ensureDefaultProfile(user);

        // Si venía del flujo antiguo de activación, invalidamos el enlace.
        activationTokenRepository.findByUser(user).ifPresent(token -> {
            token.setUsed(true);
            activationTokenRepository.save(token);
        });

        // El correo es best-effort: el Admin ya tiene la clave en pantalla.
        try {
            mailService.sendTemporaryPasswordEmail(
                user.getEmail(), user.getName(), temporaryPassword, user.getExpirationDate());
        } catch (Exception ignored) {
            // No bloqueamos la aprobación si Resend falla.
        }

        return ApproveUserResponse.builder()
            .user(toAdminResponse(user))
            .temporaryPassword(temporaryPassword)
            .message("Cuenta aprobada. Entrega la clave temporal al cliente; deberá cambiarla al entrar.")
            .build();
    }

    /**
     * Cambio de contraseña autenticado. Es obligatorio cuando
     * requiresPasswordChange = true antes de llegar al selector de perfiles.
     */
    @Transactional
    public AuthResponse changePassword(String email, String currentPassword, String newPassword) {
        User user = findByEmail(email);

        if (user.getPasswordHash() == null
                || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("La contraseña actual no es correcta");
        }
        if (newPassword == null || newPassword.length() < 8 || newPassword.length() > 72) {
            throw new IllegalArgumentException("La nueva contraseña debe tener entre 8 y 72 caracteres");
        }

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setRequiresPasswordChange(false);
        return toResponse(userRepository.save(user));
    }

    /**
     * Edición administrativa de estado, plan y fecha de expiración.
     */
    @Transactional
    public AdminUserResponse updateUser(Long userId, AdminUserUpdateRequest request) {
        User user = findById(userId);

        if (request.getName() != null && !request.getName().isBlank()) {
            user.setName(request.getName().trim());
        }
        if (request.getPhoneNumber() != null) {
            user.setPhoneNumber(request.getPhoneNumber().trim());
        }
        if (request.getPlanId() != null) {
            user.setPlan(planService.findPlan(request.getPlanId()));
        }
        if (request.getStatus() != null) {
            if (request.getStatus() == Status.ACTIVE && user.getPasswordHash() == null) {
                throw new IllegalArgumentException(
                    "La cuenta no tiene contraseña. Usa «Aprobar» para generar una clave temporal.");
            }
            user.setStatus(request.getStatus());
        }
        if (request.getExpirationDate() != null) {
            user.setExpirationDate(request.getExpirationDate());
        }

        // Al reactivar sin fecha, se calcula una membresía completa desde hoy.
        if (user.getStatus() == Status.ACTIVE && user.getExpirationDate() == null) {
            Plan plan = user.getPlan() != null ? user.getPlan() : planService.findDefaultPlan();
            int days = plan.getDurationInDays() != null ? plan.getDurationInDays() : 30;
            user.setExpirationDate(LocalDateTime.now().plusDays(days));
            user.setPlan(plan);
        }

        return toAdminResponse(userRepository.save(user));
    }

    /**
     * Flujo legado de setup-password (enlace de correo). Se conserva para no
     * romper enlaces ya enviados; también deja la membresía calculada.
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

        Plan plan = user.getPlan() != null ? user.getPlan() : planService.findDefaultPlan();
        int days = plan.getDurationInDays() != null ? plan.getDurationInDays() : 30;

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setStatus(Status.ACTIVE);
        user.setRequiresPasswordChange(false);
        user.setPlan(plan);
        user.setExpirationDate(LocalDateTime.now().plusDays(days));
        userRepository.save(user);

        profileService.ensureDefaultProfile(user);

        activationToken.setUsed(true);
        activationTokenRepository.save(activationToken);
    }

    @Transactional(readOnly = true)
    public User findByEmail(String email) {
        return userRepository.findByEmail(normalizeEmail(email))
            .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado: " + email));
    }

    private User findById(Long userId) {
        return userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado: " + userId));
    }

    /** Contraseña temporal legible: Lum- + 6 aleatorios + 1 dígito. */
    private static String generateTemporaryPassword() {
        StringBuilder builder = new StringBuilder("Lum-");
        for (int i = 0; i < 6; i++) {
            builder.append(TEMP_PASSWORD_ALPHABET.charAt(RANDOM.nextInt(TEMP_PASSWORD_ALPHABET.length())));
        }
        builder.append(RANDOM.nextInt(10));
        return builder.toString();
    }

    private static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizePaymentMethod(String paymentMethod) {
        if (paymentMethod == null || paymentMethod.isBlank()) {
            return null;
        }
        String value = paymentMethod.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "YAPE", "PLIN" -> value;
            default -> null;
        };
    }

    public AuthResponse toResponse(User user) {
        Plan plan = user.getPlan();
        return AuthResponse.builder()
            .id(user.getId())
            .name(user.getName())
            .email(user.getEmail())
            .phoneNumber(user.getPhoneNumber())
            .planId(plan == null ? null : plan.getId())
            .plan(plan == null ? null : plan.getName())
            .maxProfiles(plan == null ? null : plan.getMaxProfiles())
            .role(user.getRole().name())
            .status(user.getStatus().name())
            .requiresPasswordChange(Boolean.TRUE.equals(user.getRequiresPasswordChange()))
            .expirationDate(user.getExpirationDate())
            .build();
    }

    public AdminUserResponse toAdminResponse(User user) {
        Plan plan = user.getPlan();
        return AdminUserResponse.builder()
            .id(user.getId())
            .name(user.getName())
            .email(user.getEmail())
            .phoneNumber(user.getPhoneNumber())
            .planId(plan == null ? null : plan.getId())
            .plan(plan == null ? null : plan.getName())
            .maxProfiles(plan == null ? null : plan.getMaxProfiles())
            .role(user.getRole().name())
            .status(user.getStatus().name())
            .requiresPasswordChange(Boolean.TRUE.equals(user.getRequiresPasswordChange()))
            .expirationDate(user.getExpirationDate())
            .paymentMethod(user.getPaymentMethod())
            .voucherUrl(user.getVoucherUrl())
            .createdAt(user.getCreatedAt())
            .build();
    }
}
