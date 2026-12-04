package com.streamflix.backend.service;

import com.streamflix.backend.dto.ProfileDto;
import com.streamflix.backend.dto.ProfileRequest;
import com.streamflix.backend.dto.ProfileSessionResponse;
import com.streamflix.backend.exception.ForbiddenOperationException;
import com.streamflix.backend.model.Plan;
import com.streamflix.backend.model.Profile;
import com.streamflix.backend.model.Status;
import com.streamflix.backend.model.User;
import com.streamflix.backend.repository.ProfileRepository;
import com.streamflix.backend.repository.UserRepository;
import com.streamflix.backend.security.JwtService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

/**
 * Reglas de negocio de los perfiles (relación 1 cuenta -> N perfiles).
 *
 * - El PIN se guarda con BCrypt y nunca se devuelve.
 * - La creación respeta maxProfiles del plan (403 si se excede).
 * - Validar el PIN emite un token temporal de perfil.
 */
@Service
public class ProfileService {

    @Autowired
    private ProfileRepository profileRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlanService planService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Transactional
    public List<ProfileDto> getProfilesForUser(String email) {
        User user = findUser(email);
        List<Profile> profiles = profileRepository.findByUserIdOrderByNameAsc(user.getId());

        // Cuentas antiguas aprobadas antes de perfiles: creamos el principal.
        if (profiles.isEmpty() && user.getStatus() == Status.ACTIVE) {
            Profile created = ensureDefaultProfile(user);
            profiles = List.of(created);
        }

        return profiles.stream().map(this::toDto).toList();
    }

    @Transactional
    public ProfileDto createProfile(String email, ProfileRequest request) {
        User user = findUser(email);
        Plan plan = user.getPlan() != null ? user.getPlan() : planService.findDefaultPlan();
        int maxProfiles = plan.getMaxProfiles() != null ? plan.getMaxProfiles() : 1;

        long current = profileRepository.countByUserId(user.getId());
        if (current >= maxProfiles) {
            throw new ForbiddenOperationException(
                "Tu plan " + plan.getName() + " permite hasta " + maxProfiles
                    + " perfil(es). Elimina uno o mejora tu plan para crear más.");
        }

        String name = request.getName().trim();
        if (profileRepository.existsByUserIdAndNameIgnoreCase(user.getId(), name)) {
            throw new IllegalArgumentException("Ya existe un perfil con ese nombre en tu cuenta");
        }

        String pinHash = null;
        if (request.getPin() != null && !request.getPin().isBlank()) {
            pinHash = passwordEncoder.encode(validatePin(request.getPin()));
        }

        Profile profile = Profile.builder()
            .user(user)
            .name(name)
            .avatarUrl(trimToNull(request.getAvatarUrl()))
            .pin(pinHash)
            .isKids(Boolean.TRUE.equals(request.getIsKids()))
            .build();

        return toDto(profileRepository.save(profile));
    }

    @Transactional
    public ProfileDto updateProfile(String email, Long profileId, ProfileRequest request) {
        User user = findUser(email);
        Profile profile = getOwnedProfile(profileId, user);

        String name = request.getName().trim();
        if (!name.equalsIgnoreCase(profile.getName())
                && profileRepository.existsByUserIdAndNameIgnoreCase(user.getId(), name)) {
            throw new IllegalArgumentException("Ya existe un perfil con ese nombre en tu cuenta");
        }
        profile.setName(name);

        if (request.getAvatarUrl() != null) {
            profile.setAvatarUrl(trimToNull(request.getAvatarUrl()));
        }
        if (request.getIsKids() != null) {
            profile.setIsKids(request.getIsKids());
        }

        // null = no tocar; "" = quitar PIN; "1234" = nuevo PIN.
        if (request.getPin() != null) {
            if (request.getPin().isBlank()) {
                profile.setPin(null);
            } else {
                profile.setPin(passwordEncoder.encode(validatePin(request.getPin())));
            }
        }

        return toDto(profileRepository.save(profile));
    }

    @Transactional
    public void deleteProfile(String email, Long profileId) {
        User user = findUser(email);
        Profile profile = getOwnedProfile(profileId, user);
        profileRepository.delete(profile);
    }

    /**
     * Valida el PIN con BCrypt y devuelve el token temporal de perfil.
     */
    @Transactional(readOnly = true)
    public ProfileSessionResponse verifyPin(String email, Long profileId, String rawPin) {
        User user = findUser(email);
        Profile profile = getOwnedProfile(profileId, user);

        if (profile.getPin() != null && !profile.getPin().isBlank()) {
            String pin = rawPin == null ? "" : rawPin.trim();
            if (!passwordEncoder.matches(pin, profile.getPin())) {
                throw new ForbiddenOperationException("PIN incorrecto. Inténtalo de nuevo.");
            }
        } else if (rawPin != null && !rawPin.isBlank() && !rawPin.matches("\\d{4}")) {
            throw new IllegalArgumentException("El PIN debe tener exactamente 4 dígitos");
        }

        String token = jwtService.generateProfileToken(user.getEmail(), profile.getId());
        return ProfileSessionResponse.builder()
            .token(token)
            .profile(toDto(profile))
            .build();
    }

    /**
     * Activación directa SOLO para perfiles sin PIN. Un perfil protegido no
     * puede saltarse el teclado numérico.
     */
    @Transactional(readOnly = true)
    public ProfileSessionResponse activateProfile(String email, Long profileId) {
        User user = findUser(email);
        Profile profile = getOwnedProfile(profileId, user);

        if (profile.getPin() != null && !profile.getPin().isBlank()) {
            throw new ForbiddenOperationException(
                "Este perfil está protegido con PIN. Valídalo antes de entrar.");
        }

        String token = jwtService.generateProfileToken(user.getEmail(), profile.getId());
        return ProfileSessionResponse.builder()
            .token(token)
            .profile(toDto(profile))
            .build();
    }

    /**
     * Devuelve el perfil activo a partir del token temporal guardado en la
     * cookie HttpOnly. Valida que el token pertenezca a la cuenta autenticada.
     */
    @Transactional(readOnly = true)
    public ProfileDto getActiveProfile(String email, String profileToken) {
        if (profileToken == null || profileToken.isBlank()
                || !jwtService.isProfileToken(profileToken)) {
            return null;
        }
        Long profileId = jwtService.extractProfileId(profileToken);
        if (profileId == null) {
            return null;
        }
        String tokenEmail = jwtService.extractUsername(profileToken);
        if (tokenEmail == null || !tokenEmail.equalsIgnoreCase(email)) {
            return null;
        }
        return profileRepository.findByIdAndUserId(profileId, findUser(email).getId())
            .map(this::toDto)
            .orElse(null);
    }

    /**
     * Comprueba propiedad del perfil para endpoints que reciben profileId
     * (por ejemplo, recomendaciones). Lanza 403 si no pertenece a la cuenta.
     */
    @Transactional(readOnly = true)
    public Profile assertOwnership(String email, Long profileId) {
        return profileRepository.findByIdAndUserId(profileId, findUser(email).getId())
            .orElseThrow(() -> new ForbiddenOperationException(
                "El perfil indicado no pertenece a tu cuenta"));
    }

    @Transactional
    public Profile ensureDefaultProfile(User user) {
        List<Profile> existing = profileRepository.findByUserIdOrderByNameAsc(user.getId());
        if (!existing.isEmpty()) {
            return existing.get(0);
        }

        String baseName = user.getName() == null || user.getName().isBlank()
            ? "Principal"
            : user.getName().trim();
        if (baseName.length() > 40) {
            baseName = baseName.substring(0, 40);
        }

        Profile profile = Profile.builder()
            .user(user)
            .name(baseName)
            .isKids(false)
            .build();
        return profileRepository.save(profile);
    }

    public ProfileDto toDto(Profile profile) {
        return ProfileDto.builder()
            .id(profile.getId())
            .name(profile.getName())
            .avatarUrl(profile.getAvatarUrl())
            .isKids(Boolean.TRUE.equals(profile.getIsKids()))
            .hasPin(profile.getPin() != null && !profile.getPin().isBlank())
            .createdAt(profile.getCreatedAt())
            .build();
    }

    private Profile getOwnedProfile(Long profileId, User user) {
        return profileRepository.findByIdAndUserId(profileId, user.getId())
            .orElseThrow(() -> new ForbiddenOperationException(
                "El perfil indicado no pertenece a tu cuenta"));
    }

    private User findUser(String email) {
        return userRepository.findByEmail(
                email == null ? null : email.trim().toLowerCase(Locale.ROOT))
            .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado: " + email));
    }

    private static String validatePin(String pin) {
        String value = pin.trim();
        if (!value.matches("\\d{4}")) {
            throw new IllegalArgumentException("El PIN debe tener exactamente 4 dígitos");
        }
        return value;
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
