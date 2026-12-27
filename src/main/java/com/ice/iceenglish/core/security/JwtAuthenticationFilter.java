package com.ice.iceenglish.core.security;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> ALLOWED_ROLES = Set.of("MEMBER", "STUDENT", "TEACHER", "ADMIN");

    private final JwtService jwtService;
    private final UserRoleCache userRoleCache;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) throws ServletException {
        String path = request.getServletPath();
        return "/api/v1/auth/login".equals(path)
                || path.startsWith("/v3/api-docs")
                || path.startsWith("/swagger-ui");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        final String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            filterChain.doFilter(request, response);
            return;
        }

        final String jwt = cleanToken(authHeader);
        if (jwt.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        final String username;
        final UUID userId;
        final LocalDateTime issuedAt;
        try {
            username = jwtService.extractUsername(jwt);
            userId = jwtService.extractUserId(jwt);
            issuedAt = jwtService.extractIssuedAt(jwt);
        } catch (JwtException | IllegalArgumentException ignored) {
            // Hết hạn / sai chữ ký / sai định dạng -> không xác thực, EntryPoint sẽ trả 401
            filterChain.doFilter(request, response);
            return;
        }

        if (username != null && userId != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            String role = userRoleCache.findRole(username, userId, issuedAt)
                    .map(this::normalizeRole)
                    .orElse(null);

            if (role == null) {
                filterChain.doFilter(request, response);
                return;
            }

            // Cấp cả "ROLE_X" (cho hasRole('X')) lẫn "X" (cho hasAuthority('X'))
            // để dù controller dùng cách nào cũng không bị 403 oan.
            List<GrantedAuthority> authorities = List.of(
                    new SimpleGrantedAuthority("ROLE_" + role),
                    new SimpleGrantedAuthority(role)
            );

            UsernamePasswordAuthenticationToken authToken =
                    new UsernamePasswordAuthenticationToken(username, null, authorities);
            authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authToken);
        }

        filterChain.doFilter(request, response);
    }

    /** Bỏ "Bearer " (kể cả bị lặp khi dán vào Swagger) và dấu nháy bao quanh token. */
    private String cleanToken(String authHeader) {
        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        while (token.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            token = token.substring(BEARER_PREFIX.length()).trim();
        }
        if (token.length() >= 2 && token.startsWith("\"") && token.endsWith("\"")) {
            token = token.substring(1, token.length() - 1).trim();
        }
        return token;
    }

    /** "student", "ROLE_Student", " ADMIN " -> STUDENT / ADMIN. Trả null nếu không hợp lệ. */
    private String normalizeRole(String rawRole) {
        if (rawRole == null || rawRole.isBlank()) {
            return null;
        }
        String role = rawRole.trim().toUpperCase(Locale.ROOT);
        if (role.startsWith("ROLE_")) {
            role = role.substring(5);
        }
        return ALLOWED_ROLES.contains(role) ? role : null;
    }
}