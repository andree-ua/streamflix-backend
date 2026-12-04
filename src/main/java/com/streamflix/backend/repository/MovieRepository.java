package com.streamflix.backend.repository;

import com.streamflix.backend.model.Movie;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MovieRepository extends JpaRepository<Movie, Long> {
    Optional<Movie> findByTmdbId(Integer tmdbId);

    /**
     * Catalogo de administracion: solo peliculas con video valido.
     * Incluye las ocultas para poder auditarlas.
     */
    @Query("SELECT m FROM Movie m WHERE m.videoUrl IS NOT NULL "
            + "AND TRIM(m.videoUrl) <> '' ORDER BY m.id ASC")
    List<Movie> findAllWithValidVideoForAdmin();

    /**
     * Catalogo publico: solo peliculas visibles y reproducibles
     * (video_url no nula ni vacia).
     */
    @Query("SELECT m FROM Movie m WHERE m.isHidden = false "
            + "AND m.videoUrl IS NOT NULL AND TRIM(m.videoUrl) <> ''")
    Page<Movie> findAllWithValidVideo(Pageable pageable);

    @Query("SELECT m FROM Movie m JOIN m.genres g WHERE g.id = :genreId "
            + "AND m.isHidden = false "
            + "AND m.videoUrl IS NOT NULL AND TRIM(m.videoUrl) <> ''")
    Page<Movie> findByGenreIdWithValidVideo(@Param("genreId") Long genreId, Pageable pageable);

    @Query("SELECT m FROM Movie m JOIN m.genres g WHERE g.id = :genreId "
            + "AND m.isHidden = false")
    Page<Movie> findByGenreId(@Param("genreId") Long genreId, Pageable pageable);

    /**
     * Busqueda publica: excluye las peliculas ocultas por un administrador.
     */
    Page<Movie> findByTitleContainingIgnoreCaseAndIsHiddenFalse(String title, Pageable pageable);

    /**
     * Fallback del catalogo de tendencias: peliculas visibles.
     */
    Page<Movie> findByIsHiddenFalse(Pageable pageable);
}
