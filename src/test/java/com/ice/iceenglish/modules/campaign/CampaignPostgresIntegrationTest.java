package com.ice.iceenglish.modules.campaign;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Chạy trên bảng do Flyway tạo, đi qua đúng luật phân quyền, với đồng hồ chỉnh được để đi qua nhiều tuần. */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true", "spring.flyway.baseline-on-migrate=true", "spring.flyway.baseline-version=20",
        "spring.flyway.placeholder-replacement=false", "spring.jpa.hibernate.ddl-auto=validate" })
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "STUDENT_TEST_DB_URL", matches = ".+")
class CampaignPostgresIntegrationTest {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String SCHEMA = "campaign_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final AtomicReference<LocalDateTime> NOW = new AtomicReference<>();
    private static JdbcTemplate root;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private CampaignService service;
    private final ObjectMapper mapper = new ObjectMapper();
    private String admin;

    @TestConfiguration
    static class MovableClock {
        @Bean
        @Primary
        Clock testClock() {
            return new Clock() {
                @Override
                public ZoneId getZone() {
                    return VIETNAM;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    LocalDateTime now = NOW.get();
                    return now == null ? Instant.now() : now.atZone(VIETNAM).toInstant();
                }
            };
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        String url = System.getenv("STUDENT_TEST_DB_URL");
        String user = System.getenv("STUDENT_TEST_DB_USER");
        String password = System.getenv("STUDENT_TEST_DB_PASSWORD");
        DriverManagerDataSource base = new DriverManagerDataSource(url, user, password);
        root = new JdbcTemplate(base);
        root.execute("CREATE SCHEMA " + SCHEMA);
        String schema = Files.readString(Path.of("deploy", "schema.sql")).replace("public.", SCHEMA + ".");
        new ResourceDatabasePopulator(new ByteArrayResource(schema.getBytes(StandardCharsets.UTF_8))).execute(base);
        registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> user);
        registry.add("spring.datasource.password", () -> password);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "4");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "0");
    }

    @AfterAll
    static void cleanup() {
        if (root != null) root.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @BeforeEach
    void cleanTables() throws Exception {
        jdbc.update("DELETE FROM campaign_rounds");
        jdbc.update("DELETE FROM site_settings");
        at("2026-12-28T09:00");
        if (users.findByUsername("sep").isEmpty()) {
            users.save(User.builder().username("sep").fullName("Sếp").role("ADMIN").passwordHash(encoder.encode("mat-khau-10")).build());
        }
        admin = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"username\":\"sep\",\"password\":\"mat-khau-10\"}")).andReturn().getResponse().getContentAsString();
    }

    @Test
    void studentsAnswerWithoutAnAccountAndEachDeviceCountsOnce() throws Exception {
        save(1, round("2026-12-28", true));
        String device = UUID.randomUUID().toString();

        answer(1, device, "Dĩ An", "C").andExpect(status().isOk()).andExpect(jsonPath("$.counted").value(true))
                .andExpect(jsonPath("$.school").value("Dĩ An")).andExpect(jsonPath("$.position").value(1));
        // Bấm lại, đổi trường hay đổi đáp án vẫn là lượt đầu tiên.
        answer(1, device, "Nguyễn Trãi", "A").andExpect(jsonPath("$.school").value("Dĩ An"))
                .andExpect(jsonPath("$.schoolTotal").value(1)).andExpect(jsonPath("$.total").value(1));
        at("2026-12-28T09:01");
        answer(1, UUID.randomUUID().toString(), "Dĩ An", "A").andExpect(jsonPath("$.position").value(2))
                .andExpect(jsonPath("$.schoolTotal").value(2));
        answer(1, UUID.randomUUID().toString(), "THPT Bình An <b>", "B").andExpect(jsonPath("$.school").value("Trường khác"));

        at("2026-12-28T09:05");
        mvc.perform(get("/api/v1/campaign")).andExpect(status().isOk()).andExpect(jsonPath("$.on").value(true))
                .andExpect(jsonPath("$.current.week").value(1)).andExpect(jsonPath("$.counting").value(true))
                .andExpect(jsonPath("$.standings.length()").value(5)).andExpect(jsonPath("$.standings[2].school").value("Dĩ An"))
                .andExpect(jsonPath("$.standings[2].count").value(2)).andExpect(jsonPath("$.total").value(3));
        JsonNode week = adminRounds().get(0);
        assertEquals("Dĩ An", week.get("schools").get(0).get("school").asText());
        assertEquals(1, week.get("schools").get(0).get("correct").asInt());
        assertEquals("THPT Bình An b", week.get("otherSchools").get(0).asText());
        // Bảng lượt giải không có gì chỉ ra học sinh là ai.
        assertFalse(jdbc.queryForList("SELECT participant FROM campaign_entries", String.class).contains(device));
    }

    @Test
    void signedInStudentCountsOnceAcrossDevices() throws Exception {
        save(1, round("2026-12-28", true));
        users.save(User.builder().username("ban-a").fullName("Bạn A").role("MEMBER").passwordHash(encoder.encode("mat-khau-10")).build());
        String token = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"username\":\"ban-a\",\"password\":\"mat-khau-10\"}")).andReturn().getResponse().getContentAsString();
        for (int i = 0; i < 2; i++) {
            mvc.perform(json(post("/api/v1/campaign/entries"), Map.of("week", 1, "device", UUID.randomUUID().toString(),
                    "school", "Dĩ An", "choice", "C")).header("Authorization", "Bearer " + token))
                    .andExpect(jsonPath("$.total").value(1));
        }
    }

    @Test
    void countingStopsAfterSaturdayButTheQuestionStaysOpen() throws Exception {
        save(1, round("2026-12-28", true));
        at("2027-01-02T23:59");
        answer(1, UUID.randomUUID().toString(), "Dĩ An", "C").andExpect(jsonPath("$.counted").value(true));
        at("2027-01-03T08:00");
        answer(1, UUID.randomUUID().toString(), "Dĩ An", "C").andExpect(status().isOk())
                .andExpect(jsonPath("$.counted").value(false)).andExpect(jsonPath("$.schoolTotal").value(1));
        assertFalse(service.view().counting());
        assertEquals(1, service.view().current().week());
    }

    @Test
    void nextWeekRestsTheWinnerAndKeepsOldQuestions() throws Exception {
        Map<String, Object> first = round("2026-12-28", true);
        first.put("winner", "Dĩ An");
        save(1, first);
        save(2, round("2027-01-04", true));
        assertEquals(1, service.view().current().week());
        assertEquals(LocalDate.of(2027, 1, 4), service.view().nextOpensOn());
        answer(2, UUID.randomUUID().toString(), "Dĩ An", "C").andExpect(status().isNotFound());

        at("2027-01-04T06:00");
        save(3, round("2027-01-11", false));
        CampaignDtos.View view = service.view();
        assertEquals(2, view.current().week());
        assertEquals("Dĩ An", view.resting());
        assertEquals(List.of(1), view.past().stream().map(CampaignDtos.Round::week).toList());
        // Tuần chưa duyệt thì không hứa trước ngày mở và không lộ nội dung.
        assertNull(view.nextOpensOn());
        assertFalse(mvc.perform(get("/api/v1/campaign")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
                .contains("2027-01-11"));
    }

    @Test
    void ideasOnlyComeFromStudentsWhoAnsweredAndStayPrivate() throws Exception {
        save(1, round("2026-12-28", true));
        String device = UUID.randomUUID().toString();
        Map<String, Object> idea = Map.of("week", 1, "device", device, "idea", "Giả sử giám thị là crush");
        mvc.perform(json(post("/api/v1/campaign/ideas"), idea)).andExpect(status().isConflict());
        answer(1, device, "Dĩ An", "C").andExpect(status().isOk());
        mvc.perform(json(post("/api/v1/campaign/ideas"), idea)).andExpect(status().isNoContent());
        assertEquals("Giả sử giám thị là crush", adminRounds().get(0).get("ideas").get(0).get("idea").asText());
        assertFalse(mvc.perform(get("/api/v1/campaign")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
                .contains("crush"));
    }

    @Test
    void onlyTheAdminEditsAndOnlyCompleteQuestionsArePublished() throws Exception {
        mvc.perform(get("/api/v1/admin/campaign/rounds")).andExpect(status().isUnauthorized());
        mvc.perform(json(put("/api/v1/admin/campaign/rounds/1"), round("2026-12-28", true))).andExpect(status().isUnauthorized());

        Map<String, Object> incomplete = round("2026-12-28", true);
        incomplete.put("explanation", " ");
        asAdmin(put("/api/v1/admin/campaign/rounds/1"), incomplete).andExpect(status().isBadRequest());
        Map<String, Object> badVideo = round("2026-12-28", true);
        badVideo.put("videoUrl", "https://tiktok.com.example.org/x");
        asAdmin(put("/api/v1/admin/campaign/rounds/1"), badVideo).andExpect(status().isBadRequest());
        badVideo.put("videoUrl", "https://www.tiktok.com/@ice.english2/video/1");
        asAdmin(put("/api/v1/admin/campaign/rounds/1"), badVideo).andExpect(status().isOk());

        answer(1, "ngan", "Dĩ An", "C").andExpect(status().isBadRequest());
        answer(1, UUID.randomUUID().toString(), "Dĩ An", "E").andExpect(status().isBadRequest());
        answer(9, UUID.randomUUID().toString(), "Dĩ An", "A").andExpect(status().isNotFound());

        answer(1, UUID.randomUUID().toString(), "Dĩ An", "C").andExpect(status().isOk());
        mvc.perform(delete("/api/v1/admin/campaign/rounds/1").header("Authorization", "Bearer " + admin)).andExpect(status().isConflict());
    }

    @Test
    void importFillsTheCalendarWithoutTouchingApprovedWeeks() throws Exception {
        save(1, round("2026-12-28", true));
        Map<String, Object> draft = new LinkedHashMap<>(Map.of("week", 2, "opensOn", "2027-01-04", "situation", "5 trường ngồi chung một phòng thi",
                "topic", "Điền từ vào quảng cáo", "published", true));
        Map<String, Object> changed = round("2026-12-28", false);
        changed.put("week", 1);
        changed.put("situation", "Bị ghi đè");
        asAdmin(post("/api/v1/admin/campaign/import"), List.of(changed, draft)).andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(1)).andExpect(jsonPath("$.skipped").value(1));
        JsonNode rounds = adminRounds();
        assertEquals("Mai thi luôn thì sao?", rounds.get(1).get("situation").asText());
        assertFalse(rounds.get(0).get("published").asBoolean(), "Nhập từ tệp luôn là bản nháp, chờ ICE duyệt");
    }

    @Test
    void adminTurnsTheCampaignOffAndChangesSchools() throws Exception {
        asAdmin(put("/api/v1/admin/site"), Map.of("info", Map.of("campaign", Map.of("off", true, "schools",
                List.of("Dĩ An", "Dĩ An", " Bình Phú "), "examId", UUID.randomUUID().toString())))).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/campaign")).andExpect(jsonPath("$.on").value(false))
                .andExpect(jsonPath("$.schools.length()").value(2)).andExpect(jsonPath("$.schools[1]").value("Bình Phú"))
                .andExpect(jsonPath("$.examId").isNotEmpty());
    }

    /* ── Tiện ích ── */

    private static void at(String localTime) {
        NOW.set(LocalDateTime.parse(localTime));
    }

    private static Map<String, Object> round(String opensOn, boolean published) {
        Map<String, Object> round = new LinkedHashMap<>();
        round.put("opensOn", opensOn);
        round.put("situation", "Mai thi luôn thì sao?");
        round.put("topic", "Sắp xếp câu");
        round.put("question", "Chọn thứ tự đúng.");
        round.put("options", List.of("a", "b", "c", "d"));
        round.put("answer", "C");
        round.put("explanation", "Câu nêu vấn đề đứng trước.");
        round.put("published", published);
        return round;
    }

    private void save(int week, Map<String, Object> round) throws Exception {
        asAdmin(put("/api/v1/admin/campaign/rounds/" + week), round).andExpect(status().isOk());
    }

    private JsonNode adminRounds() throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/admin/campaign/rounds").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ResultActions answer(int week, String device, String school, String choice) throws Exception {
        return mvc.perform(json(post("/api/v1/campaign/entries"),
                Map.of("week", week, "device", device, "school", school, "choice", choice)));
    }

    private ResultActions asAdmin(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return mvc.perform(json(request, body).header("Authorization", "Bearer " + admin));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType("application/json").content(mapper.writeValueAsString(body));
    }
}
