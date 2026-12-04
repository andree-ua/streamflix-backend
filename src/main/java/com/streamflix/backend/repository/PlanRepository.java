package com.streamflix.backend.repository;

import com.streamflix.backend.model.Plan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PlanRepository extends JpaRepository<Plan, Long> {

    Optional<Plan> findByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCase(String name);
}
