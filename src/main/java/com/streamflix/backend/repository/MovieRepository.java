package com.streamflix.backend.repository;

import com.streamflix.backend.model.Movie;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface MovieRepository extends JpaRepository<Movie, Long> {
    Optional<Movie> findByTmdbId(Integer tmdbId);
    Page<Movie> findByTitleContainingIgnoreCase(String title, Pageable pageable);

    /**
     * Catalogo publico: solo peliculas reproducibles (video_url no nula ni vacia).
     * Evita que el frontend reciba titulos que no se pueden reproducir.
     */
    @Query("SELECT m FROM Movie m WHERE m.videoUrl IS NOT NULL AND TRIM(m.videoUrl) <> ''")
    Page<Movie> findAllWithValidVideo(Pageable pageable);

    @Query("SELECT m FROM Movie m JOIN m.genres g WHERE g.id = :genreId "
            + "AND m.videoUrl IS NOT NULL AND TRIM(m.videoUrl) <> ''")
    Page<Movie> findByGenreIdWithValidVideo(@Param("genreId") Long genreId, Pageable pageable);

    @Query("SELECT m FROM Movie m JOIN m.genres g WHERE g.id = :genreId")
    Page<Movie> findByGenreId(@Param("genreId") Long genreId, Pageable pageable);
}
