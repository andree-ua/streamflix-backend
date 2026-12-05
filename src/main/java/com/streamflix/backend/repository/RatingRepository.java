package com.streamflix.backend.repository;

import com.streamflix.backend.model.Rating;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RatingRepository extends JpaRepository<Rating, Long> {
    Optional<Rating> findByUserIdAndMovieId(Long userId, Long movieId);
    Optional<Rating> findByProfileIdAndMovieId(Long profileId, Long movieId);
    Page<Rating> findByUserId(Long userId, Pageable pageable);
    Page<Rating> findByProfileId(Long profileId, Pageable pageable);
    long countByProfileId(Long profileId);
    Page<Rating> findByMovieId(Long movieId, Pageable pageable);
}
