package com.streamflix.backend.service;

import com.streamflix.backend.dto.RecommendationDto;
import com.streamflix.backend.model.Profile;
import com.streamflix.backend.model.RecommendationLog;
import com.streamflix.backend.repository.MovieRepository;
import com.streamflix.backend.repository.ProfileRepository;
import com.streamflix.backend.repository.RecommendationLogRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistencia de recommendations_log en una transacción INDEPENDIENTE.
 *
 * Si la migración de la base aún no añadió profile_id (o conserva user_id como
 * NOT NULL), el fallo del log no debe revertir la respuesta de recomendaciones.
 * Por eso se aísla con REQUIRES_NEW y el llamador captura la excepción.
 */
@Service
public class RecommendationLogService {

    private static final BigDecimal MAX_SCORE = new BigDecimal("9.9999");

    @Autowired
    private RecommendationLogRepository recommendationLogRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private ProfileRepository profileRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveLogs(Long profileId, List<RecommendationDto> recommendations, String algorithm) {
        if (recommendations == null || recommendations.isEmpty()) {
            return;
        }

        Profile profile = profileRepository.getReferenceById(profileId);
        List<RecommendationLog> logs = new ArrayList<>();

        for (RecommendationDto dto : recommendations) {
            if (dto == null || dto.getMovie() == null || dto.getMovie().getId() == null) {
                continue;
            }
            BigDecimal logScore = dto.getScore();
            if (logScore != null) {
                // La columna score es DECIMAL(5,4): evita overflow con voteAverage=10.
                logScore = logScore.max(BigDecimal.ZERO).min(MAX_SCORE);
            }
            BigDecimal finalScore = logScore;
            movieRepository.findById(dto.getMovie().getId()).ifPresent(movie ->
                logs.add(RecommendationLog.builder()
                    .profile(profile)
                    .movie(movie)
                    .score(finalScore)
                    .algorithmUsed(algorithm)
                    .reason(dto.getReason())
                    .build()));
        }

        if (!logs.isEmpty()) {
            recommendationLogRepository.saveAll(logs);
        }
    }
}
