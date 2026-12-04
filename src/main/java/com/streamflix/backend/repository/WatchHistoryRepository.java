package com.streamflix.backend.repository;

import com.streamflix.backend.model.WatchHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface WatchHistoryRepository extends JpaRepository<WatchHistory, Long> {

    Optional<WatchHistory> findByProfileIdAndMovieId(Long profileId, Long movieId);

    Page<WatchHistory> findByProfileIdOrderByLastWatchedAtDesc(Long profileId, Pageable pageable);
}
