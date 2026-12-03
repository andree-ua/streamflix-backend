package com.streamflix.backend.repository;

import com.streamflix.backend.model.ActivationToken;
import com.streamflix.backend.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface ActivationTokenRepository extends JpaRepository<ActivationToken, Long> {

    Optional<ActivationToken> findByToken(UUID token);

    Optional<ActivationToken> findByUser(User user);
}
