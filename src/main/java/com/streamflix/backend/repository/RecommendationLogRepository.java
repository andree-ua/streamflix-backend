package com.streamflix.backend.repository;

import com.streamflix.backend.model.RecommendationLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RecommendationLogRepository extends JpaRepository<RecommendationLog, Long> {

    Page<RecommendationLog> findByProfileIdOrderByCreatedAtDesc(Long profileId, Pageable pageable);

    Page<RecommendationLog> findByProfileIdOrderByScoreDesc(Long profileId, Pageable pageable);
}
