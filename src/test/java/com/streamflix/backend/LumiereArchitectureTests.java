package com.streamflix.backend;

import com.streamflix.backend.dto.AuthResponse;
import com.streamflix.backend.dto.PlanDto;
import com.streamflix.backend.dto.ProfileDto;
import com.streamflix.backend.dto.ProfileRequest;
import com.streamflix.backend.dto.RegisterRequest;
import com.streamflix.backend.exception.ForbiddenOperationException;
import com.streamflix.backend.model.Status;
import com.streamflix.backend.model.User;
import com.streamflix.backend.repository.UserRepository;
import com.streamflix.backend.security.JwtService;
import com.streamflix.backend.service.AuthService;
import com.streamflix.backend.service.ExpirationService;
import com.streamflix.backend.service.PlanService;
import com.streamflix.backend.service.ProfileService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Valida la arquitectura final: cuenta -> perfiles (1:N), límite del plan,
 * PIN con BCrypt + token temporal, clave temporal y expiración por cron.
 */
@SpringBootTest
@ActiveProfiles("test")
class LumiereArchitectureTests {

    @Autowired
    private AuthService authService;

    @Autowired
    private ProfileService profileService;

    @Autowired
    private PlanService planService;

    @Autowired
    private ExpirationService expirationService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtService jwtService;

    @Test
    void flujoCompletoDeCuentaYPerfiles() {
        PlanDto basic = planService.getAllPlans().stream()
            .filter(plan -> plan.getMaxProfiles() != null && plan.getMaxProfiles() == 2)
            .findFirst()
            .orElseGet(() -> planService.getAllPlans().get(0));

        String email = "arquitectura-" + System.nanoTime() + "@lumiere.test";
        RegisterRequest register = new RegisterRequest();
        register.setName("Cuenta de Prueba");
        register.setEmail(email);
        register.setPhoneNumber("+51999999999");
        register.setPaymentMethod("YAPE");
        register.setPlanId(basic.getId());
        register.setVoucherUrl("data:image/png;base64,AAAA");

        AuthResponse pending = authService.register(register);
        assertEquals("PENDING", pending.getStatus());
        assertEquals(basic.getId(), pending.getPlanId());

        // Aprobación: clave temporal, activación, expiración y perfil principal.
        var approval = authService.approveUser(pending.getId());
        assertNotNull(approval.getTemporaryPassword());
        assertFalse(approval.getTemporaryPassword().isBlank());
        assertEquals("ACTIVE", approval.getUser().getStatus());
        assertTrue(approval.getUser().getRequiresPasswordChange());
        assertNotNull(approval.getUser().getExpirationDate());
        assertTrue(approval.getUser().getExpirationDate().isAfter(LocalDateTime.now()));

        List<ProfileDto> profiles = profileService.getProfilesForUser(email);
        assertEquals(1, profiles.size());
        assertFalse(profiles.get(0).getHasPin());

        // Segundo perfil con PIN (el plan Básico permite 2).
        ProfileRequest second = new ProfileRequest();
        second.setName("Perfil con PIN");
        second.setPin("1234");
        second.setIsKids(false);
        ProfileDto protectedProfile = profileService.createProfile(email, second);
        assertTrue(protectedProfile.getHasPin());

        // Tercer perfil: 403 por límite del plan.
        ProfileRequest third = new ProfileRequest();
        third.setName("Perfil extra");
        assertThrows(ForbiddenOperationException.class,
            () -> profileService.createProfile(email, third));

        // PIN incorrecto -> 403; PIN correcto -> token temporal de perfil.
        assertThrows(ForbiddenOperationException.class,
            () -> profileService.verifyPin(email, protectedProfile.getId(), "9999"));

        var session = profileService.verifyPin(email, protectedProfile.getId(), "1234");
        assertNotNull(session.getToken());
        assertTrue(jwtService.isProfileToken(session.getToken()));
        assertEquals(protectedProfile.getId(), jwtService.extractProfileId(session.getToken()));

        // La clave temporal se cambia una vez y deja de ser obligatorio.
        AuthResponse changed = authService.changePassword(
            email, approval.getTemporaryPassword(), "NuevaClave123");
        assertFalse(changed.getRequiresPasswordChange());

        // El cron marca EXPIRED cuando la fecha ya pasó.
        User user = userRepository.findByEmail(email).orElseThrow();
        user.setExpirationDate(LocalDateTime.now().minusMinutes(1));
        userRepository.save(user);
        expirationService.expireMembershipsNow();
        assertEquals(Status.EXPIRED, userRepository.findByEmail(email).orElseThrow().getStatus());
    }
}
