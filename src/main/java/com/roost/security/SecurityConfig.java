package com.roost.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final AuthenticationProvider authenticationProvider;
    private final RestAuthenticationEntryPoint authenticationEntryPoint;

    // Comma-separated allowlist, e.g. "https://harrington.co.ke,https://admin.roost.app".
    // Local dev defaults to "*" for convenience -- the native Flutter app
    // never sends an Origin header at all, so this setting only ever
    // matters for browser-based callers. The aws profile (the one the EC2
    // service runs) has no wildcard fallback: it trusts only the origins
    // listed in application-aws.properties, plus anything added through
    // the CORS_ALLOWED_ORIGINS environment variable.
    @Value("${app.cors.allowed-origins:*}")
    private String allowedOriginsProperty;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthFilter, AuthenticationProvider authenticationProvider,
                          RestAuthenticationEntryPoint authenticationEntryPoint) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.authenticationProvider = authenticationProvider;
        this.authenticationEntryPoint = authenticationEntryPoint;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .authorizeHttpRequests(auth -> auth
                // Spring Security also checks the internal error dispatch. Without
                // this, an error raised outside a controller (or an unmapped path)
                // is re-dispatched to /error, denied as anonymous, and reaches the
                // client as an empty 401/403 that hides the real status.
                .requestMatchers("/error").permitAll()
                // Uptime monitors cannot log in. Only the health endpoint is exposed
                // (see management.endpoints.web.exposure.include).
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/api/auth/**").permitAll()
                // Require auth for all property endpoints except GET and POST report
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/properties/**").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/properties/*/report").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/properties/endorse/*").permitAll()
                // hasAuthority, not hasRole -- User.getAuthorities() returns the raw
                // role name ("ADMIN"), not Spring's expected "ROLE_ADMIN" prefix.
                .requestMatchers("/api/admin/**").hasAuthority("ADMIN")
                .anyRequest().authenticated()
            )
            .exceptionHandling(ex -> ex.authenticationEntryPoint(authenticationEntryPoint))
            .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authenticationProvider(authenticationProvider)
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            // ── Security response headers ───────────────────────────────
            .headers(headers -> headers
                // Strict-Transport-Security: max-age=31536000; includeSubDomains; preload
                // Tells browsers to only connect over HTTPS for 1 year.
                // Only sent over HTTPS (TLS is terminated in front of the app), so local
                // dev over plain HTTP is unaffected.
                .httpStrictTransportSecurity(hsts -> hsts
                        .maxAgeInSeconds(31_536_000)  // 1 year
                        .includeSubDomains(true)
                        .preload(true))
                // X-Content-Type-Options: nosniff — prevents MIME-sniffing attacks
                .contentTypeOptions(cto -> {})
                // X-Frame-Options: DENY — blocks clickjacking via iframes
                .frameOptions(frame -> frame.deny())
                // Content-Security-Policy: frame-ancestors 'none' — CSP-level
                // clickjacking prevention (modern browsers prefer this over X-Frame-Options)
                .contentSecurityPolicy(csp ->
                        csp.policyDirectives("frame-ancestors 'none'"))
            );

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        List<String> origins = Arrays.stream(allowedOriginsProperty.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        configuration.setAllowedOriginPatterns(origins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Cache-Control", "Accept"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}

