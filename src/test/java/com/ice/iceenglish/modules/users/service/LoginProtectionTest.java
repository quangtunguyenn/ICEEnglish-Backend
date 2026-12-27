package com.ice.iceenglish.modules.users.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class LoginProtectionTest {

    @Test
    void refusesAtOnceWhenTheQueueIsFullAndGivesUpAfterTheWait() throws Exception {
        LoginProtection protection = new LoginProtection(1, 1, 1, 10, 300);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<String> slow = CompletableFuture.supplyAsync(() -> protection.hash(() -> {
            started.countDown();
            await(release);
            return "hash";
        }));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        CompletableFuture<Integer> waiting = CompletableFuture.supplyAsync(() -> statusOf(protection));
        Thread.sleep(200);
        long before = System.nanoTime();
        assertEquals(503, statusOf(protection));
        assertTrue(System.nanoTime() - before < 500_000_000L, "Hàng chờ đầy thì không đợi");
        assertEquals(503, waiting.get(5, TimeUnit.SECONDS));
        release.countDown();
        assertEquals("hash", slow.get(5, TimeUnit.SECONDS));
        assertEquals("next", protection.hash(() -> "next"), "Chỗ được trả lại sau mỗi lần từ chối");
    }

    private static int statusOf(LoginProtection protection) {
        return assertThrows(ResponseStatusException.class, () -> protection.hash(() -> "never")).getStatusCode().value();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
