package com.ice.iceenglish.core.security;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtSigningKeyTest {
    @Test
    void validatesKeyBeforeServingRequests() {
        JwtService service = new JwtService(Clock.systemUTC());
        ReflectionTestUtils.setField(service, "secretKey",
                Base64.getEncoder().encodeToString(new byte[32]));
        assertDoesNotThrow(service::validateSigningKey);

        ReflectionTestUtils.setField(service, "secretKey", Base64.getEncoder().encodeToString(new byte[8]));
        assertThrows(RuntimeException.class, service::validateSigningKey);
    }

    @Test
    void tokenContainsAccountIdentity() {
        JwtService service = new JwtService(Clock.systemUTC());
        ReflectionTestUtils.setField(service, "secretKey",
                Base64.getEncoder().encodeToString(new byte[32]));
        ReflectionTestUtils.setField(service, "jwtExpiration", 60000L);
        ReflectionTestUtils.setField(service, "learnerExpiration", 120000L);
        UUID id = UUID.randomUUID();
        String token = service.generateToken("student", "STUDENT", id);
        assertEquals("student", service.extractUsername(token));
        assertEquals(id, service.extractUserId(token));
        // Học sinh giữ đăng nhập lâu hơn giáo viên và quản trị.
        for (var expected : Map.of("STUDENT", 120L, "MEMBER", 120L, "TEACHER", 60L, "ADMIN", 60L).entrySet()) {
            String session = service.generateToken("someone", expected.getKey(), id);
            long seconds = (service.extractClaim(session, Claims::getExpiration).getTime()
                    - service.extractClaim(session, Claims::getIssuedAt).getTime()) / 1000;
            assertEquals(expected.getValue(), seconds, expected.getKey());
        }
    }
}
