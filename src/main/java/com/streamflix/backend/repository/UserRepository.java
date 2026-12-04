package com.streamflix.backend.repository;

import com.streamflix.backend.model.Status;
import com.streamflix.backend.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    List<User> findByStatus(Status status);

    List<User> findByStatusAndExpirationDateBefore(Status status, LocalDateTime now);

    boolean existsByEmail(String email);

    long countByStatus(Status status);

    long countByPlanId(Long planId);
}
