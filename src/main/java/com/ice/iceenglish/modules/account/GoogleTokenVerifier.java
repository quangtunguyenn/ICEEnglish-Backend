package com.ice.iceenglish.modules.account;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SigningKeyResolverAdapter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Kiểm tra mã đăng nhập mà nút "Đăng nhập bằng Google" gửi về: đúng chữ ký của Google, đúng ứng dụng, còn hạn.
 * https://developers.google.com/identity/gsi/web/guides/verify-google-id-token
 */
@Slf4j
@Component
public class GoogleTokenVerifier {

    public record Identity(String subject, String email, String fullName) {
    }

    private static final URI KEYS_URL = URI.create("https://www.googleapis.com/oauth2/v3/certs");
    private static final Set<String> ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Duration KEYS_TTL = Duration.ofHours(6);
    private static final Duration MIN_REFRESH = Duration.ofMinutes(1);

    private final ObjectMapper mapper;
    private final Clock serverClock;
    private volatile Map<String, Key> keys = Map.of();
    private volatile Instant loadedAt = Instant.EPOCH;

    public GoogleTokenVerifier(ObjectMapper mapper, Clock serverClock) {
        this.mapper = mapper;
        this.serverClock = serverClock;
    }

    public Identity verify(String credential, String clientId) {
        if (credential == null || credential.isBlank() || credential.length() > 4_000) {
            throw rejected();
        }
        Claims claims;
        try {
            claims = Jwts.parserBuilder()
                    .setClock(() -> Date.from(serverClock.instant()))
                    .setAllowedClockSkewSeconds(60)
                    .setSigningKeyResolver(new SigningKeyResolverAdapter() {
                        @Override
                        @SuppressWarnings("rawtypes")
                        public Key resolveSigningKey(JwsHeader header, Claims ignored) {
                            if (!"RS256".equals(header.getAlgorithm())) {
                                throw new JwtException("Unexpected algorithm");
                            }
                            return key(header.getKeyId());
                        }
                    })
                    .build().parseClaimsJws(credential).getBody();
        } catch (JwtException | IllegalArgumentException invalid) {
            throw rejected();
        }
        String email = claims.get("email", String.class);
        if (!clientId.equals(claims.getAudience()) || !ISSUERS.contains(claims.getIssuer())
                || claims.getSubject() == null || email == null
                || !Boolean.parseBoolean(String.valueOf(claims.get("email_verified")))) {
            throw rejected();
        }
        return new Identity(claims.getSubject(), email.trim().toLowerCase(Locale.ROOT), claims.get("name", String.class));
    }

    private Key key(String id) {
        Key known = keys.get(id == null ? "" : id);
        Instant now = serverClock.instant();
        boolean stale = now.isAfter(loadedAt.plus(KEYS_TTL));
        // Google đổi khóa định kỳ: gặp mã khóa lạ thì tải lại, nhưng không quá mỗi phút một lần.
        if (stale || (known == null && now.isAfter(loadedAt.plus(MIN_REFRESH)))) {
            synchronized (this) {
                if (serverClock.instant().isAfter(loadedAt.plus(stale ? KEYS_TTL : MIN_REFRESH))) {
                    keys = download();
                    loadedAt = serverClock.instant();
                }
            }
            known = keys.get(id == null ? "" : id);
        }
        if (known == null) {
            throw new JwtException("Unknown key");
        }
        return known;
    }

    Map<String, Key> download() {
        try {
            HttpResponse<String> response = HttpClient.newBuilder().connectTimeout(TIMEOUT).build().send(
                    HttpRequest.newBuilder(KEYS_URL).timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IOException("status " + response.statusCode());
            }
            return parse(response.body());
        } catch (IOException | GeneralSecurityException failure) {
            log.warn("Không tải được khóa của Google: {}", failure.getMessage());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (!keys.isEmpty()) {
            return keys;
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Chưa kết nối được với Google. Bạn thử lại hoặc đăng nhập bằng email.");
    }

    Map<String, Key> parse(String json) throws IOException, GeneralSecurityException {
        Map<String, Key> parsed = new HashMap<>();
        KeyFactory factory = KeyFactory.getInstance("RSA");
        for (JsonNode node : mapper.readTree(json).path("keys")) {
            if ("RSA".equals(node.path("kty").asText())) {
                parsed.put(node.path("kid").asText(), factory.generatePublic(new RSAPublicKeySpec(
                        unsigned(node.path("n").asText()), unsigned(node.path("e").asText()))));
            }
        }
        return Map.copyOf(parsed);
    }

    private static BigInteger unsigned(String base64Url) {
        return new BigInteger(1, Base64.getUrlDecoder().decode(base64Url));
    }

    private static ResponseStatusException rejected() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "Google chưa xác nhận được tài khoản này. Bạn thử lại hoặc đăng nhập bằng email.");
    }
}
