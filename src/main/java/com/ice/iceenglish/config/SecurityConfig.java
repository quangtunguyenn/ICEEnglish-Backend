package com.ice.iceenglish.config;

import com.ice.iceenglish.core.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            @org.springframework.beans.factory.annotation.Value("${management.server.port:-1}") int managementPort) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator", "/actuator/**").access((authentication, context) -> {
                            var request = context.getRequest();
                            String remote = request.getRemoteAddr();
                            return new AuthorizationDecision(managementPort > 0
                                    && request.getLocalPort() == managementPort
                                    && ("127.0.0.1".equals(remote) || "::1".equals(remote)
                                            || "0:0:0:0:0:0:0:1".equals(remote)));
                        })
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // Bắt buộc: nếu controller ném exception (500/400/404), Spring forward sang
                        // /error.
                        // Nếu /error bị chặn thì mọi lỗi thật đều bị hiển thị thành 403.
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/ping").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/consultation-requests").permitAll()
                        .requestMatchers("/api/v1/guest/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/google",
                                "/api/v1/auth/forgot-password", "/api/v1/auth/links/*", "/api/v1/auth/verify-email",
                                "/api/v1/auth/unsubscribe",
                                "/api/v1/events", "/api/v1/enrollments", "/api/v1/enrollments/*/claim",
                                "/api/v1/enrollments/*/activation", "/api/v1/payments/sepay",
                                "/api/v1/campaign/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/site", "/api/v1/site/teacher-photo",
                                "/api/v1/enrollments/*", "/api/v1/reports/*", "/api/v1/campaign", "/api/v1/campaign/**").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/campaign/seats/*").permitAll()
                        // Tài khoản miễn phí (MEMBER) chỉ tự quản lý tài khoản và dữ liệu tự học của mình;
                        // nội dung thì dùng các API /guest như khách. Mọi API còn lại dành cho học viên và nhân sự.
                        .requestMatchers("/api/v1/auth/profile", "/api/v1/account", "/api/v1/account/**").authenticated()
                        .requestMatchers(
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/swagger-resources/**",
                                "/webjars/**")
                        .permitAll()
                        .anyRequest().hasAnyAuthority("STUDENT", "TEACHER", "ADMIN",
                                "ROLE_STUDENT", "ROLE_TEACHER", "ROLE_ADMIN"))
                // Mặc định Spring Security trả 403 cho cả trường hợp "chưa xác thực"
                // (token sai/hết hạn/không có). Tách ra để dễ debug:
                // 401 = token có vấn đề, 403 = đã đăng nhập nhưng không đủ quyền.
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, e) -> writeError(response,
                                HttpServletResponse.SC_UNAUTHORIZED, "UNAUTHORIZED",
                                "Token thiếu, sai, hết hạn hoặc user/role không hợp lệ"))
                        .accessDeniedHandler((request, response, e) -> writeError(response,
                                HttpServletResponse.SC_FORBIDDEN, "FORBIDDEN",
                                "Bạn đã đăng nhập nhưng không đủ quyền truy cập API này")))
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @org.springframework.beans.factory.annotation.Value("${app.cors.allowed-origins:http://localhost:3000,http://localhost:5173}") String allowedOrigins) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "Origin",
                "X-Guest-Attempt", "X-Seat"));
        configuration.setExposedHeaders(List.of("Authorization"));
        configuration.setAllowCredentials(false);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    private static void writeError(HttpServletResponse response, int status, String error, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(
                "{\"status\":" + status + ",\"error\":\"" + error + "\",\"message\":\"" + message + "\"}");
    }
}