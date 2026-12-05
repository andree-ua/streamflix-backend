package com.streamflix.backend.config;

import com.streamflix.backend.security.JwtAuthenticationFilter;
import com.streamflix.backend.security.UserDetailsServiceImpl;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Seguridad Fase 2B: JWT en cookies HttpOnly + Spring Security 6.
 *
 * Publico:  POST /api/auth/register, POST /api/auth/login, POST /api/auth/logout,
 *           GET  /api/auth/health, GET /api/movies/**
 * Privado:  el resto de /api/** (CLIENTE o ADMIN). /api/admin/** exige ADMIN.
 *           La modificacion de la fuente de video (PUT /api/movies/{id}/video)
 *           queda restringida a ADMIN.
 *
 * No se usa WebSecurityConfigurerAdapter (deprecado desde Spring Security 5.7).
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Autowired
    private UserDetailsServiceImpl userDetailsService;

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    /** Origenes exactos permitidos, configurables por variable de entorno. */
    @Value("${app.cors.allowed-origins:http://localhost:5173}")
    private String allowedOrigins;

    /** Patrones (ej. https://*.onrender.com), configurables por variable de entorno. */
    @Value("${app.cors.allowed-origin-patterns:https://*.onrender.com}")
    private String allowedOriginPatterns;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            // Stateless + cookies HttpOnly SameSite=None; Secure (frontend y backend
            // en dominios distintos). CSRF se desactiva porque no hay Authorization
            // header ni sesion implicita; con SameSite=None conviene evaluar un
            // token CSRF en una fase posterior.
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(session ->
                session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                // Health check publico para el cron-job externo (sin token).
                // Sin metodo explicito para aceptar tambien HEAD de monitores.
                .requestMatchers("/api/auth/health").permitAll()
                .requestMatchers(HttpMethod.POST,
                    "/api/auth/register",
                    "/api/auth/login",
                    "/api/auth/logout",
                    "/api/auth/setup-password").permitAll()
                // Catalogo publico (solo lectura).
                .requestMatchers(HttpMethod.GET, "/api/movies/**").permitAll()
                // Rating / "Me gusta": solo cuentas autenticadas.
                .requestMatchers(HttpMethod.POST, "/api/movies/*/rate")
                    .hasAnyRole("CLIENTE", "ADMIN")
                // Seguridad critica: solo un ADMIN puede cambiar la URL del
                // video. Un CLIENTE autenticado no debe poder alterar el catalogo.
                .requestMatchers(HttpMethod.PUT, "/api/movies/*/video").hasRole("ADMIN")
                // Resto de escrituras de peliculas: requieren autenticacion.
                .requestMatchers("/api/movies/**").hasAnyRole("CLIENTE", "ADMIN")
                // Catálogo de planes editable: la landing y el registro lo leen.
                .requestMatchers(HttpMethod.GET, "/api/plans/**").permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/**").hasAnyRole("CLIENTE", "ADMIN")
                .anyRequest().permitAll()
            )
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, authException) ->
                    writeJsonError(response, HttpServletResponse.SC_UNAUTHORIZED, "No autenticado"))
                .accessDeniedHandler((request, response, accessDeniedException) ->
                    writeJsonError(response, HttpServletResponse.SC_FORBIDDEN, "Acceso denegado"))
            )
            .authenticationProvider(authenticationProvider())
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        // setAllowedOriginPatterns acepta origenes exactos y comodines,
        // y es compatible con allowCredentials(true).
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .collect(Collectors.toList());

        List<String> originPatterns = Arrays.stream(allowedOriginPatterns.split(","))
                .map(String::trim)
                .filter(pattern -> !pattern.isEmpty())
                .collect(Collectors.toList());

        origins.addAll(originPatterns);
        config.setAllowedOriginPatterns(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("Authorization", "Content-Disposition"));
        // Necesario para que el navegador acepte/envie las cookies de auth.
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    private static void writeJsonError(HttpServletResponse response, int status, String message)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"status\":" + status + ",\"message\":\"" + message + "\"}");
    }
}
