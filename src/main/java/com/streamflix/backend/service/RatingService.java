package com.streamflix.backend.service;

import com.streamflix.backend.dto.RatingResponse;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.model.Profile;
import com.streamflix.backend.model.Rating;
import com.streamflix.backend.repository.MovieRepository;
import com.streamflix.backend.repository.ProfileRepository;
import com.streamflix.backend.repository.RatingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Guarda el "Me gusta" / calificación del perfil activo.
 *
 * La fila de ratings queda asociada a profile_id (y a user_id, que sigue
 * siendo NOT NULL por compatibilidad). Si el perfil ya calificó la película,
 * se actualiza el score en vez de duplicar el registro.
 */
@Service
public class RatingService {

    private static final BigDecimal MIN_SCORE = new BigDecimal("1.0");
    private static final BigDecimal MAX_SCORE = new BigDecimal("5.0");

    @Autowired
    private RatingRepository ratingRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private ProfileRepository profileRepository;

    @Transactional
    public RatingResponse rateMovie(Profile profile, Long movieId, BigDecimal score) {
        // Recargamos el perfil dentro de esta transacción para poder acceder a
        // su usuario (relación lazy) sin depender de una sesión ya cerrada.
        Profile managedProfile = profileRepository.findById(profile.getId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "Perfil no encontrado con ID: " + profile.getId()));

        Movie movie = movieRepository.findById(movieId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Película no encontrada con ID: " + movieId));

        if (movie.isHidden()) {
            throw new IllegalArgumentException("Película no disponible");
        }

        BigDecimal normalized = normalizeScore(score);

        // Primero buscamos el rating del perfil. Si no existe, reutilizamos el
        // de la cuenta (dato legacy o fila creada antes de los perfiles) para
        // respetar la clave única (user_id, movie_id).
        Rating rating = ratingRepository
                .findByProfileIdAndMovieId(managedProfile.getId(), movieId)
                .orElseGet(() -> ratingRepository
                        .findByUserIdAndMovieId(managedProfile.getUser().getId(), movieId)
                        .orElse(null));

        if (rating == null) {
            rating = Rating.builder()
                    .user(managedProfile.getUser())
                    .profile(managedProfile)
                    .movie(movie)
                    .rating(normalized)
                    .build();
        } else {
            rating.setProfile(managedProfile);
            rating.setRating(normalized);
        }

        Rating saved = ratingRepository.save(rating);

        return RatingResponse.builder()
                .message("Calificación guardada correctamente")
                .movieId(movie.getId())
                .profileId(managedProfile.getId())
                .score(saved.getRating())
                .build();
    }

    private BigDecimal normalizeScore(BigDecimal score) {
        BigDecimal value = score == null ? MAX_SCORE : score;
        if (value.compareTo(MIN_SCORE) < 0) {
            value = MIN_SCORE;
        } else if (value.compareTo(MAX_SCORE) > 0) {
            value = MAX_SCORE;
        }
        return value.setScale(1, RoundingMode.HALF_UP);
    }
}
