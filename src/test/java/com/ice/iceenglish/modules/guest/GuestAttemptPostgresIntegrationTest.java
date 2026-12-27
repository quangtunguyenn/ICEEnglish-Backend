package com.ice.iceenglish.modules.guest;

import com.ice.iceenglish.core.time.ServerTime;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "GUEST_TEST_DB_URL", matches = ".+")
class GuestAttemptPostgresIntegrationTest {
    private static final String SCHEMA = "guest_test_" + UUID.randomUUID().toString().replace("-", "");
    private static JdbcTemplate root;
    @Autowired private GuestAttemptRepository repository;
    @Autowired private TransactionTemplate tx;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String url = System.getenv("GUEST_TEST_DB_URL");
        String user = System.getenv("GUEST_TEST_DB_USER");
        String password = System.getenv("GUEST_TEST_DB_PASSWORD");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        root.execute("CREATE SCHEMA " + SCHEMA);
        String isolated = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V20__Create_guest_attempts.sql"))
                .execute(new DriverManagerDataSource(isolated, user, password));
        registry.add("spring.datasource.url", () -> isolated);
        registry.add("spring.datasource.username", () -> user);
        registry.add("spring.datasource.password", () -> password);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "5");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "0");
    }

    @AfterAll
    static void cleanup() {
        if (root != null) root.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void roundTripsStateAndKeepsVietnamWallClockTime() {
        LocalDateTime now = LocalDateTime.now(ServerTime.CLOCK).truncatedTo(ChronoUnit.MICROS);
        UUID part = UUID.randomUUID();
        UUID question = UUID.randomUUID();
        Map<UUID, Integer> recommended = new HashMap<>();
        recommended.put(part, null);
        Map<UUID, String> answers = new HashMap<>();
        answers.put(question, null);
        UUID id = repository.save(attempt(now, part, recommended, answers)).getId();

        GuestAttempt loaded = repository.findById(id).orElseThrow();
        assertEquals(now, loaded.getStartedAt());
        assertEquals(List.of(part), loaded.getPartOrder());
        assertEquals(recommended, loaded.getRecommendedTimes());
        assertEquals(answers, loaded.getAnswers());
        assertEquals(now, jdbc.queryForObject("SELECT started_at FROM guest_attempts WHERE id = ?",
                LocalDateTime.class, id));
        assertTrue(repository.countByStartedAtAfter(now.minusHours(24)) >= 1);
    }

    @Test
    void rowLockPreventsLostUpdates() {
        UUID part = UUID.randomUUID();
        UUID id = repository.save(attempt(LocalDateTime.now(ServerTime.CLOCK), part,
                new HashMap<>(), null)).getId();
        CompletableFuture.allOf(IntStream.range(0, 20).mapToObj(i -> CompletableFuture.runAsync(() ->
                tx.executeWithoutResult(status -> {
                    GuestAttempt attempt = repository.findLockedById(id).orElseThrow();
                    Map<UUID, Integer> seconds = new HashMap<>(attempt.getPartSeconds());
                    seconds.merge(part, 1, Integer::sum);
                    attempt.setPartSeconds(seconds);
                }))).toArray(CompletableFuture[]::new)).join();
        assertEquals(20, repository.findById(id).orElseThrow().getPartSeconds().get(part));
    }

    private static GuestAttempt attempt(LocalDateTime startedAt, UUID part,
            Map<UUID, Integer> recommended, Map<UUID, String> answers) {
        return GuestAttempt.builder().examId(UUID.randomUUID()).mode("MOCK").startedAt(startedAt)
                .totalQuestions(1).partOrder(List.of(part)).partSeconds(new HashMap<>())
                .recommendedTimes(recommended).answers(answers).build();
    }
}
