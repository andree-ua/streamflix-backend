package com.streamflix.backend.controller;

import com.streamflix.backend.dto.PlanDto;
import com.streamflix.backend.dto.PlanRequest;
import com.streamflix.backend.service.PlanService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Catálogo público de planes (landing y registro). */
@RestController
@RequestMapping("/api/plans")
public class PlanController {

    @Autowired
    private PlanService planService;

    @GetMapping
    public ResponseEntity<List<PlanDto>> getAll() {
        return ResponseEntity.ok(planService.getAllPlans());
    }

    @GetMapping("/{id}")
    public ResponseEntity<PlanDto> get(@PathVariable Long id) {
        return ResponseEntity.ok(planService.getPlan(id));
    }
}
