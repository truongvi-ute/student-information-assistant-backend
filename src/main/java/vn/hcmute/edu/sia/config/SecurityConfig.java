package vn.hcmute.edu.sia.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import vn.hcmute.edu.sia.dto.response.ApiErrorResponse;
import vn.hcmute.edu.sia.security.JwtAuthenticationFilter;
import vn.hcmute.edu.sia.security.PasswordChangeRequiredFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

        private final JwtAuthenticationFilter jwtAuthenticationFilter;
        private final ObjectMapper objectMapper;
        private final String frontendOrigin;

        public SecurityConfig(
                JwtAuthenticationFilter jwtAuthenticationFilter,
                ObjectMapper objectMapper,
                @Value("${app.frontend-origin}") String frontendOrigin
        ) {
                this.jwtAuthenticationFilter = jwtAuthenticationFilter;
                this.objectMapper = objectMapper;
                this.frontendOrigin = frontendOrigin;
        }

        @Bean
        public SecurityFilterChain securityFilterChain(
                HttpSecurity http
        ) throws Exception {

                http
                .cors(cors -> {})
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                        "/api/auth/register",
                        "/api/auth/register/resend-otp",
                        "/api/auth/register/verify-otp",
                        "/api/auth/login",
                        "/api/auth/refresh",
                        "/api/auth/logout",
                        "/api/auth/forgot-password",
                        "/api/auth/forgot-password/resend-otp",
                        "/api/auth/forgot-password/verify-otp",
                        "/api/auth/reset-password",
                                "/api/chat/ai/guest/**",
                                "/api/internal/**",
                                "/chat-websocket",
                                "/chat-websocket/**"
                        ).permitAll()
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/health",
                                "/api/documents/*/content",
                                "/api/documents/*/preview",
                                "/api/documents/*/download"
                        ).permitAll()

                        .requestMatchers(HttpMethod.HEAD, "/api/health").permitAll()
                        .anyRequest().authenticated()
                )

                .formLogin(form -> form.disable())
                .httpBasic(httpBasic -> httpBasic.disable())
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint((request, response, authException) ->
                                writeErrorResponse(
                                        response,
                                        HttpStatus.UNAUTHORIZED,
                                        "Authentication is required or access token has expired."
                                )
                        )
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeErrorResponse(
                                        response,
                                        HttpStatus.FORBIDDEN,
                                        "You do not have permission to access this resource."
                                )
                        )
                )

                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                )
                .addFilterAfter(
                        new PasswordChangeRequiredFilter(objectMapper),
                        JwtAuthenticationFilter.class
                );

                return http.build();
        }


        @Bean
        public CorsConfigurationSource corsConfigurationSource() {

                CorsConfiguration configuration =
                        new CorsConfiguration();

                configuration.setAllowedOrigins(
                        List.of(frontendOrigin)
                );

                configuration.setAllowedMethods(
                        List.of(
                                "GET",
                                "POST",
                                "PUT",
                                "PATCH",
                                "DELETE",
                                "OPTIONS"
                        )
                );

                configuration.setAllowedHeaders(
                        List.of("*")
                );

                configuration.setExposedHeaders(
                        List.of("Content-Disposition", "X-Allow-Download")
                );

                configuration.setAllowCredentials(true);

                UrlBasedCorsConfigurationSource source =
                        new UrlBasedCorsConfigurationSource();

                source.registerCorsConfiguration(
                        "/**",
                        configuration
                );

                return source;
        }

        private void writeErrorResponse(
                HttpServletResponse response,
                HttpStatus status,
                String message
        ) throws IOException {
                response.setStatus(status.value());
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                objectMapper.writeValue(
                        response.getOutputStream(),
                        new ApiErrorResponse(
                                status.value(),
                                status.getReasonPhrase(),
                                message,
                                OffsetDateTime.now()
                        )
                );
        }

}
