package com.streamflix.backend.service;

import com.streamflix.backend.dto.MovieDto;
import com.streamflix.backend.dto.RecommendationDto;
import com.streamflix.backend.model.Genre;
import com.streamflix.backend.model.Movie;
import com.streamflix.backend.model.Profile;
import com.streamflix.backend.model.User;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

public class DecisionTreeNode {

    public interface DecisionCondition {
        boolean test(Profile profile, User user, List<Movie> watchedMovies, Map<Long, BigDecimal> userRatings, List<Genre> topGenres);
    }

    public interface RecommendationStrategy {
        List<RecommendationDto> execute(
                Profile profile,
                User user,
                List<Movie> watchedMovies,
                Map<Long, BigDecimal> userRatings,
                List<Genre> topGenres,
                RecommendationService service,
                int limit
        );
    }

    private final String name;
    private final DecisionCondition condition;
    private DecisionTreeNode left;  // Si la condición es TRUE
    private DecisionTreeNode right; // Si la condición es FALSE
    private RecommendationStrategy leafStrategy; // Si es un nodo hoja

    public DecisionTreeNode(String name, DecisionCondition condition) {
        this.name = name;
        this.condition = condition;
    }

    public DecisionTreeNode(String name, RecommendationStrategy leafStrategy) {
        this.name = name;
        this.condition = null;
        this.leafStrategy = leafStrategy;
    }

    public boolean isLeaf() {
        return leafStrategy != null;
    }

    public List<RecommendationDto> evaluate(
            Profile profile,
            User user,
            List<Movie> watchedMovies,
            Map<Long, BigDecimal> userRatings,
            List<Genre> topGenres,
            RecommendationService service,
            int limit) {

        if (isLeaf()) {
            return leafStrategy.execute(profile, user, watchedMovies, userRatings, topGenres, service, limit);
        }

        if (condition != null && condition.test(profile, user, watchedMovies, userRatings, topGenres)) {
            return left != null ? left.evaluate(profile, user, watchedMovies, userRatings, topGenres, service, limit) : List.of();
        } else {
            return right != null ? right.evaluate(profile, user, watchedMovies, userRatings, topGenres, service, limit) : List.of();
        }
    }

    public void setLeft(DecisionTreeNode left) {
        this.left = left;
    }

    public void setRight(DecisionTreeNode right) {
        this.right = right;
    }

    public String getName() {
        return name;
    }
}
