package com.ice.iceenglish.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.util.Base64;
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
        UUID id = UUID.randomUUID();
        String token = service.generateToken("student", "STUDENT", id);
        assertEquals("student", service.extractUsername(token));
        assertEquals(id, service.extractUserId(token));
    }
}
