package com.ice.iceenglish.core.security;

import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserRoleCacheTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2027, 1, 5, 9, 0);

    @Test
    void sessionIssuedBeforeThePasswordChangeStopsWorking() {
        UserRepository repository = mock(UserRepository.class);
        UUID id = UUID.randomUUID();
        when(repository.findByUsername("student")).thenReturn(Optional.of(
                User.builder().id(id).username("student").role("STUDENT").sessionsValidFrom(NOW).build()));
        UserRoleCache cache = new UserRoleCache(repository, 0);
        assertTrue(cache.findRole("student", id, NOW.minusSeconds(1)).isEmpty());
        assertTrue(cache.findRole("student", id, null).isEmpty());
        assertEquals("STUDENT", cache.findRole("student", id, NOW).orElseThrow());
    }

    @Test
    void cachedTokenStopsWorkingOnDeactivationAndWorksAgainAfterReactivation() {
        UserRepository repository = mock(UserRepository.class);
        UUID id = UUID.randomUUID();
        User user = User.builder().id(id).username("student").role("STUDENT").build();
        when(repository.findByUsername("student")).thenReturn(Optional.of(user));
        when(repository.isSessionValid(id, "student", NOW)).thenReturn(true, false);
        UserRoleCache cache = new UserRoleCache(repository, 60);
        assertEquals("STUDENT", cache.findRole("student", id, NOW).orElseThrow());
        assertEquals("STUDENT", cache.findRole("student", id, NOW).orElseThrow());
        user.setIsActive(false);
        assertTrue(cache.findRole("student", id, NOW).isEmpty());
        assertTrue(cache.findRole("student", id, NOW).isEmpty());
        user.setIsActive(true);
        assertEquals("STUDENT", cache.findRole("student", id, NOW).orElseThrow());
    }

    @Test
    void oldIdentityCannotAuthenticateAfterUsernameIsReused() {
        UserRepository repository = mock(UserRepository.class);
        UUID oldId = UUID.randomUUID();
        UUID newId = UUID.randomUUID();
        User oldUser = User.builder().id(oldId).username("student").role("STUDENT").build();
        User newUser = User.builder().id(newId).username("student").role("STUDENT").build();
        when(repository.findByUsername("student")).thenReturn(Optional.of(oldUser), Optional.of(newUser), Optional.of(newUser));
        UserRoleCache cache = new UserRoleCache(repository, 60);
        assertEquals("STUDENT", cache.findRole("student", oldId, NOW).orElseThrow());
        assertTrue(cache.findRole("student", oldId, NOW).isEmpty());
        assertTrue(cache.findRole("student", oldId, NOW).isEmpty());
        assertEquals("STUDENT", cache.findRole("student", newId, NOW).orElseThrow());
    }
}
