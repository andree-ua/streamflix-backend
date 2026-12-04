package com.streamflix.backend.repository;

import com.streamflix.backend.model.Profile;
import com.streamflix.backend.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProfileRepository extends JpaRepository<Profile, Long> {

    List<Profile> findByUserOrderByNameAsc(User user);

    List<Profile> findByUserIdOrderByNameAsc(Long userId);

    long countByUserId(Long userId);

    boolean existsByUserIdAndNameIgnoreCase(Long userId, String name);

    Optional<Profile> findByIdAndUserId(Long id, Long userId);
}
