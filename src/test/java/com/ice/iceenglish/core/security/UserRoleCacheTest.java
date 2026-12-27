package com.ice.iceenglish.core.security;

import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserRoleCacheTest {
    @Test
    void cachedTokenStopsWorkingOnDeactivationAndWorksAgainAfterReactivation() {
        UserRepository repository = mock(UserRepository.class);
        UUID id = UUID.randomUUID();
        User user = User.builder().id(id).username("student").role("STUDENT").build();
        when(repository.findByUsername("student")).thenReturn(Optional.of(user));
        when(repository.existsByIdAndUsernameAndIsActiveTrue(id, "student")).thenReturn(true, false);
        UserRoleCache cache = new UserRoleCache(repository, 60);
        assertEquals("STUDENT", cache.findRole("student", id).orElseThrow());
        assertEquals("STUDENT", cache.findRole("student", id).orElseThrow());
        user.setIsActive(false);
        assertTrue(cache.findRole("student", id).isEmpty());
        assertTrue(cache.findRole("student", id).isEmpty());
        user.setIsActive(true);
        assertEquals("STUDENT", cache.findRole("student", id).orElseThrow());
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
        assertEquals("STUDENT", cache.findRole("student", oldId).orElseThrow());
        assertTrue(cache.findRole("student", oldId).isEmpty());
        assertTrue(cache.findRole("student", oldId).isEmpty());
        assertEquals("STUDENT", cache.findRole("student", newId).orElseThrow());
    }
}
