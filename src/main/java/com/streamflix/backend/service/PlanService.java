package com.streamflix.backend.service;

import com.streamflix.backend.dto.PlanDto;
import com.streamflix.backend.dto.PlanRequest;
import com.streamflix.backend.exception.ForbiddenOperationException;
import com.streamflix.backend.model.Plan;
import com.streamflix.backend.repository.PlanRepository;
import com.streamflix.backend.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@Service
public class PlanService {

    @Autowired
    private PlanRepository planRepository;

    @Autowired
    private UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<PlanDto> getAllPlans() {
        return planRepository.findAll().stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public PlanDto getPlan(Long id) {
        return toDto(findPlan(id));
    }

    @Transactional
    public PlanDto createPlan(PlanRequest request) {
        if (planRepository.existsByNameIgnoreCase(request.getName().trim())) {
            throw new IllegalArgumentException("Ya existe un plan con ese nombre");
        }
        Plan plan = Plan.builder()
            .name(request.getName().trim())
            .price(request.getPrice())
            .durationInDays(request.getDurationInDays())
            .maxProfiles(request.getMaxProfiles())
            .features(normalizeFeatures(request.getFeatures()))
            .build();
        return toDto(planRepository.save(plan));
    }

    @Transactional
    public PlanDto updatePlan(Long id, PlanRequest request) {
        Plan plan = findPlan(id);
        String newName = request.getName().trim();

        planRepository.findByNameIgnoreCase(newName)
            .filter(other -> !other.getId().equals(id))
            .ifPresent(other -> {
                throw new IllegalArgumentException("Ya existe un plan con ese nombre");
            });

        plan.setName(newName);
        plan.setPrice(request.getPrice());
        plan.setDurationInDays(request.getDurationInDays());
        plan.setMaxProfiles(request.getMaxProfiles());
        plan.setFeatures(normalizeFeatures(request.getFeatures()));
        return toDto(planRepository.save(plan));
    }

    @Transactional
    public void deletePlan(Long id) {
        Plan plan = findPlan(id);
        long assignedUsers = userRepository.countByPlanId(id);
        if (assignedUsers > 0) {
            throw new ForbiddenOperationException(
                "No se puede eliminar el plan porque tiene " + assignedUsers + " cuenta(s) asignada(s)."
            );
        }
        planRepository.delete(plan);
    }

    /** Plan por defecto (STANDARD) o el primero disponible. */
    @Transactional(readOnly = true)
    public Plan findDefaultPlan() {
        return planRepository.findByNameIgnoreCase("STANDARD")
            .orElseGet(() -> planRepository.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException(
                    "No hay planes configurados. Ejecuta el seed de planes.")));
    }

    /**
     * Resuelve el plan de un registro: por id, por nombre/código o el default.
     * El código legacy BASIC/STANDARD/PREMIUM se traduce al nombre comercial.
     */
    @Transactional(readOnly = true)
    public Plan resolvePlan(Long planId, String planNameOrCode) {
        if (planId != null) {
            return findPlan(planId);
        }
        if (planNameOrCode != null && !planNameOrCode.isBlank()) {
            String value = planNameOrCode.trim();
            Plan byName = planRepository.findByNameIgnoreCase(value).orElse(null);
            if (byName != null) {
                return byName;
            }
            String translated = switch (value.toUpperCase(Locale.ROOT)) {
                case "BASIC", "BASICO", "BÁSICO" -> "Básico";
                case "STANDARD", "ESTANDAR", "ESTÁNDAR" -> "Estándar";
                case "PREMIUM" -> "Premium";
                default -> value;
            };
            Plan byTranslated = planRepository.findByNameIgnoreCase(translated).orElse(null);
            if (byTranslated != null) {
                return byTranslated;
            }
        }
        return findDefaultPlan();
    }

    public Plan findPlan(Long id) {
        return planRepository.findById(id)
            .orElseThrow(() -> new IllegalArgumentException("Plan no encontrado: " + id));
    }

    public PlanDto toDto(Plan plan) {
        return PlanDto.builder()
            .id(plan.getId())
            .name(plan.getName())
            .price(plan.getPrice())
            .durationInDays(plan.getDurationInDays())
            .maxProfiles(plan.getMaxProfiles())
            .features(parseFeatures(plan.getFeatures()))
            .build();
    }

    /** Convierte el texto editable (una feature por línea) en una lista. */
    public static List<String> parseFeatures(String features) {
        if (features == null || features.isBlank()) {
            return List.of();
        }
        return Arrays.stream(features.split("\\r?\\n|,"))
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .toList();
    }

    private static String normalizeFeatures(String features) {
        if (features == null) {
            return null;
        }
        return features.replace("\r\n", "\n").trim();
    }

    /** Precio de referencia usado solo si la BD no tuviera planes. */
    public static Plan basicPlan() {
        return Plan.builder()
            .name("Básico")
            .price(new BigDecimal("4.99"))
            .durationInDays(30)
            .maxProfiles(2)
            .features("Catálogo completo\nCalidad Full HD\n2 perfiles")
            .build();
    }
}
