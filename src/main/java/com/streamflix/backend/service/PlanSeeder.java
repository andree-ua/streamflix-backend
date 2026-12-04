package com.streamflix.backend.service;

import com.streamflix.backend.model.Plan;
import com.streamflix.backend.repository.PlanRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Seed idempotente de los tres planes comerciales de Lumière.
 *
 * Se ejecuta al arrancar la aplicación y solo inserta los que falten, de modo
 * que el Admin puede editar precios/duración/maxProfiles sin que el arranque
 * los pise.
 */
@Component
@Order(1)
public class PlanSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(PlanSeeder.class);

    @Autowired
    private PlanRepository planRepository;

    @Override
    public void run(String... args) {
        seed("Básico", new BigDecimal("4.99"), 30, 2,
            "Catálogo completo\nCalidad Full HD\n2 perfiles\nRecomendaciones esenciales");
        seed("Estándar", new BigDecimal("8.99"), 30, 4,
            "Catálogo completo\nCalidad 4K HDR\n4 perfiles\nDescargas offline\nRecomendaciones personalizadas");
        seed("Premium", new BigDecimal("12.99"), 30, 6,
            "Catálogo completo\nCalidad 4K HDR + Dolby Atmos\n6 perfiles\nDescargas offline\nLos tres modelos de IA");

        log.info("Planes disponibles: {}", planRepository.count());
    }

    private void seed(String name, BigDecimal price, int duration, int maxProfiles, String features) {
        if (planRepository.existsByNameIgnoreCase(name)) {
            return;
        }
        planRepository.save(Plan.builder()
            .name(name)
            .price(price)
            .durationInDays(duration)
            .maxProfiles(maxProfiles)
            .features(features)
            .build());
        log.info("Plan creado: {} ({} perfiles)", name, maxProfiles);
    }
}
