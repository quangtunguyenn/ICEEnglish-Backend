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
import java.util.ArrayList;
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
        jdbc.update("DELETE FROM campaign_seats");
        jdbc.update("DELETE FROM campaign_rounds");
        jdbc.update("DELETE FROM campaign_classes");
        jdbc.update("DELETE FROM site_settings");
        at("2026-12-28T09:00");
        if (users.findByUsername("sep").isEmpty()) {
            users.save(User.builder().username("sep").fullName("Sếp").role("ADMIN").passwordHash(encoder.encode("mat-khau-10")).build());
        }
        signInAdmin();
    }

    /** Phiên đăng nhập có hạn, nên sang tuần khác thì đăng nhập lại. */
    private void signInAdmin() throws Exception {
        admin = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"username\":\"sep\",\"password\":\"mat-khau-10\"}")).andReturn().getResponse().getContentAsString();
    }

    @Test
    void studentsGetAScoreWithoutAnAccountAndEachDeviceCountsOnce() throws Exception {
        save(1, round("2026-12-28", 6));
        String device = device();

        answer(1, device, "Dĩ An", "CCCA--").andExpect(status().isBadRequest());
        answer(1, device, "Dĩ An", "CCCAA-").andExpect(status().isOk()).andExpect(jsonPath("$.counted").value(true))
                .andExpect(jsonPath("$.school").value("Dĩ An")).andExpect(jsonPath("$.position").value(1));
        // Làm thêm câu thì cập nhật bài, nhưng trường và thứ tự giữ như lần đầu.
        at("2026-12-28T09:01");
        answer(1, device(), "Dĩ An", "AAAAAA").andExpect(jsonPath("$.position").value(2));
        at("2026-12-28T09:02");
        answer(1, device, "Nguyễn Trãi", "CCCAAC").andExpect(jsonPath("$.school").value("Dĩ An"))
                .andExpect(jsonPath("$.position").value(1));
        answer(1, device, "Dĩ An", "AAAAA-").andExpect(status().isOk());
        assertEquals(4, jdbc.queryForObject("SELECT correct FROM campaign_entries WHERE answered = 6 AND answers LIKE 'C%'", Integer.class));
        answer(1, device(), "THPT Lạ Hoắc <b>", "BBBBBB").andExpect(jsonPath("$.school").value("Trường khác"));

        JsonNode stats = stats(1);
        assertEquals("Dĩ An", stats.get("schools").get(0).get("school").asText());
        assertEquals(2, stats.get("schools").get(0).get("count").asInt());
        assertEquals("THPT Lạ Hoắc b", stats.get("otherSchools").get(0).get("school").asText());
        assertEquals(1, stats.get("otherSchools").get(0).get("count").asInt());
        assertEquals("[1,1,1,0,0]", stats.get("questions").get(0).get("picks").toString());
        assertEquals(2, stats.get("questions").get(0).get("wrong").asInt());
        // Bảng lượt làm không có gì chỉ ra học sinh là ai.
        assertFalse(jdbc.queryForList("SELECT participant FROM campaign_entries", String.class).contains(device));
    }

    @Test
    void signedInStudentCountsOnceAcrossDevices() throws Exception {
        save(1, round("2026-12-28", 5));
        users.save(User.builder().username("ban-a").fullName("Bạn A").role("MEMBER").passwordHash(encoder.encode("mat-khau-10")).build());
        String token = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"username\":\"ban-a\",\"password\":\"mat-khau-10\"}")).andReturn().getResponse().getContentAsString();
        for (int i = 0; i < 2; i++) {
            mvc.perform(json(post("/api/v1/campaign/entries"), Map.of("week", 1, "device", device(), "school", "Dĩ An",
                    "answers", "CCCCC")).header("Authorization", "Bearer " + token)).andExpect(jsonPath("$.position").value(1));
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM campaign_entries", Integer.class));
    }

    @Test
    void everySchoolIsRankedByHowManyStudentsJoinedTheEpisode() throws Exception {
        save(1, round("2026-12-28", 5));
        assertEquals(new CampaignDtos.Board(List.of(), 0, null, 0, 0), board());
        entries(1, "Trường khác", 4);
        entries(1, "Dĩ An", 2);
        // Trường ngoài năm trường của video vẫn có tên trên bảng, gõ kiểu nào cũng về một mối.
        answer(1, device(), "thpt ben cat", "CCCCC").andExpect(jsonPath("$.school").value("Bến Cát"));
        answer(1, device(), "Trường THPT Bến Cát", "CCCCC").andExpect(jsonPath("$.position").value(2));
        answer(1, device(), "Bến Cát", "CCCCC").andExpect(jsonPath("$.board.schools[0].school").value("Bến Cát"))
                .andExpect(jsonPath("$.board.schools[0].count").value(3)).andExpect(jsonPath("$.board.total").value(9));
        assertEquals(new CampaignDtos.Board(List.of(new CampaignDtos.SchoolCount("Bến Cát", 3),
                new CampaignDtos.SchoolCount("Dĩ An", 2)), 4, null, 0, 9), board());
        mvc.perform(get("/api/v1/campaign/rounds/1")).andExpect(jsonPath("$.board.total").value(9));
    }

    @Test
    void aTypedSchoolJoinsTheBoardOnceTheOwnerListsIt() throws Exception {
        save(1, round("2026-12-28", 5));
        answer(1, device(), "Trường Mới Xây", "CCCCC").andExpect(jsonPath("$.school").value("Trường khác"));
        answer(1, device(), "mới xây", "CCCCC").andExpect(status().isOk());
        JsonNode typed = stats(1).get("otherSchools");
        assertEquals(1, typed.size(), "Hai cách viết là một trường");
        assertEquals(2, typed.get(0).get("count").asInt());
        assertEquals(2, board().others());
        assertFalse(mvc.perform(get("/api/v1/campaign")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8).contains("Mới Xây"), "Chữ học sinh tự gõ không lên trang");
    }

    @Test
    void aVideoWithOnlyAFewQuestionsStillCounts() throws Exception {
        save(1, round("2026-12-28", 3));
        answer(1, device(), "Dĩ An", "CC-").andExpect(status().isBadRequest());
        answer(1, device(), "Dĩ An", "CCA").andExpect(status().isOk()).andExpect(jsonPath("$.counted").value(true));
        save(2, round("2026-12-28", 40));
        Map<String, Object> tooLong = round("2026-12-28", 41);
        asAdmin(put("/api/v1/admin/campaign/rounds/3"), tooLong).andExpect(status().isBadRequest());
    }

    @Test
    void anExtraEpisodeInTheMiddleOfTheWeekLocksOnTheSameSunday() throws Exception {
        save(1, round("2026-12-28", 5));
        Map<String, Object> extra = round("2026-12-30", 3);
        extra.put("noSession", true);
        save(24, extra);
        at("2026-12-30T09:00");
        assertEquals(24, service.view().current().week());
        assertEquals(java.time.LocalDateTime.parse("2027-01-03T18:00"), service.view().current().closesAt());
        assertNull(service.view().nextSessionAt(), "Chưa đặt giờ chữa chung thì không hứa buổi nào");
        answer(1, device(), "Dĩ An", "CCCCC").andExpect(jsonPath("$.counted").value(true));
        answer(24, device(), "Dĩ An", "CCC").andExpect(jsonPath("$.counted").value(true)).andExpect(jsonPath("$.board.total").value(1));
    }

    @Test
    void theExamQuestionCanBeAnsweredAfterTheScore() throws Exception {
        save(1, round("2026-12-28", 5));
        String device = device();
        answer(1, device, "Dĩ An", "CCCCC").andExpect(status().isOk());
        for (String takes : new String[] { "YES", "" }) {
            mvc.perform(json(post("/api/v1/campaign/entries"), Map.of("week", 1, "device", device, "school", "Dĩ An",
                    "answers", "CCCCC", "takesExam", takes))).andExpect(status().isOk());
        }
        assertEquals("YES", jdbc.queryForObject("SELECT takes_exam FROM campaign_entries", String.class));
    }

    @Test
    void raceLocksOnSundayEveningButTheExerciseStaysOpen() throws Exception {
        save(1, round("2026-12-28", 5));
        at("2027-01-03T17:59");
        answer(1, device(), "Dĩ An", "CCCCC").andExpect(jsonPath("$.counted").value(true));
        at("2027-01-03T18:00");
        answer(1, device(), "Dĩ An", "CCCCC").andExpect(status().isOk()).andExpect(jsonPath("$.counted").value(false));
        signInAdmin();
        assertEquals(1, stats(1).get("schools").get(0).get("count").asInt());
        assertFalse(service.view().counting());
        assertEquals(1, service.view().current().week());
    }

    @Test
    void nextWeekRestsTheWinnerAndNeverLeaksWhatIsComing() throws Exception {
        Map<String, Object> first = round("2026-12-28", 5);
        first.put("winner", "Dĩ An");
        save(1, first);
        Map<String, Object> second = round("2027-01-04", 5);
        second.put("title", "Tình huống bí mật");
        save(2, second);
        assertEquals(LocalDate.of(2027, 1, 4), service.view().nextOpensOn());
        String page = mvc.perform(get("/api/v1/campaign")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(page.contains("bí mật"));
        mvc.perform(get("/api/v1/campaign/rounds/2")).andExpect(status().isNotFound());
        answer(2, device(), "Dĩ An", "CCCCC").andExpect(status().isNotFound());

        at("2027-01-04T06:00");
        signInAdmin();
        Map<String, Object> draft = round("2027-01-11", 5);
        draft.put("published", false);
        save(3, draft);
        entries(2, "Dĩ An", 35);
        entries(2, "Nguyễn Trãi", 31);
        CampaignDtos.View view = service.view();
        assertEquals(2, view.current().week());
        assertEquals(new CampaignDtos.Board(List.of(new CampaignDtos.SchoolCount("Nguyễn Trãi", 31)), 0, "Dĩ An", 35, 66), view.current().board());
        assertEquals(List.of(1), view.past().stream().map(CampaignDtos.PastRound::week).toList());
        assertNull(view.nextOpensOn(), "Tuần chưa duyệt thì không hứa trước ngày mở");
        mvc.perform(get("/api/v1/campaign/rounds/1")).andExpect(jsonPath("$.questions.length()").value(5));
    }

    @Test
    void eachEpisodeChoosesItsOwnClosingTimeAndItCanBeMoved() throws Exception {
        Map<String, Object> week = round("2026-12-28", 5);
        week.put("closesAt", "2026-12-30T21:30:00");
        save(1, week);
        at("2026-12-30T21:29");
        signInAdmin();
        answer(1, device(), "Dĩ An", "CCCCC").andExpect(jsonPath("$.counted").value(true));
        at("2026-12-30T21:30");
        answer(1, device(), "Dĩ An", "CCCCC").andExpect(jsonPath("$.counted").value(false)).andExpect(jsonPath("$.board.total").value(1));
        // Gia hạn thì các bạn làm trong khoảng đó được tính luôn.
        week.put("closesAt", "2027-01-05T22:00:00");
        save(1, week);
        assertTrue(service.view().counting());
        assertEquals(2, board().total());
        for (String wrong : List.of("2026-12-27T18:00:00", "2026-12-28T00:00:00", "2027-06-01T00:00:00")) {
            week.put("closesAt", wrong);
            asAdmin(put("/api/v1/admin/campaign/rounds/1"), week).andExpect(status().isBadRequest());
        }
    }

    @Test
    void theBusiestSchoolIsHonouredAtClosingAndGoesOnAirNextEpisode() throws Exception {
        save(1, round("2026-12-28", 5));
        Map<String, Object> second = round("2027-01-04", 5);
        second.put("closesAt", "2027-01-08T20:00:00");
        save(2, second);
        entries(1, "Trường khác", 9);
        entries(1, "Dĩ An", 3);
        entries(1, "Nguyễn Trãi", 2);
        assertNull(service.view().current().winner(), "Chưa khóa sổ thì chưa có trường thắng");
        at("2027-01-03T18:00");
        service.evictView();
        assertEquals("Dĩ An", service.view().current().winner());

        at("2027-01-04T06:00");
        signInAdmin();
        entries(2, "Dĩ An", 8);
        entries(2, "Nguyễn Trãi", 4);
        entries(2, "Bến Cát", 4);
        CampaignDtos.Board board = board();
        assertEquals("Dĩ An", board.resting(), "Trường vừa thắng lên sóng, nhường bảng xếp hạng cho trường khác");
        assertEquals("Dĩ An", service.view().past().get(0).winner());
        at("2027-01-08T20:00");
        signInAdmin();
        service.evictView();
        assertNull(service.view().current().winner(), "Hai trường bằng nhau thì chờ ICE chọn");
        assertTrue(stats(2).get("winner").isNull());
        assertEquals("Dĩ An", stats(2).get("resting").asText());
        second.put("winner", "Bến Cát");
        save(2, second);
        assertEquals("Bến Cát", service.view().current().winner());
        assertEquals("Bến Cát", stats(2).get("winner").asText());
    }

    @Test
    void seatFollowsTheNextSessionEvenWhenItIsTakenBeforeTheScheduleIsReady() throws Exception {
        Map<String, Object> form = Map.of("name", "Minh Anh", "phone", "0901234567", "consent", true);
        String early = body(mvc.perform(json(post("/api/v1/campaign/seats"), form)).andExpect(status().isCreated())).get("id").asText();
        mvc.perform(get("/api/v1/campaign/seats/" + early)).andExpect(jsonPath("$.week").value(0))
                .andExpect(jsonPath("$.sessionAt").value(org.hamcrest.Matchers.nullValue()));

        UUID exam = privateExam();
        Map<String, Object> next = round("2027-01-04", 5);
        next.put("examId", exam.toString());
        next.put("sessionAt", "2027-01-10T20:00:00");
        next.put("published", false);
        save(2, next);
        assertNull(service.view().nextSessionAt(), "Ngày trong bản nháp chưa phải lời hẹn");
        next.put("published", true);
        save(2, next);
        mvc.perform(get("/api/v1/campaign/seats/" + early)).andExpect(jsonPath("$.week").value(2))
                .andExpect(jsonPath("$.sessionAt").value(org.hamcrest.Matchers.startsWith("2027-01-10T20:00")))
                .andExpect(jsonPath("$.examId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.examOpensOn").value("2027-01-04"));
        String start = "/api/v1/guest/exams/" + exam + "/start";
        mvc.perform(post(start).header("X-Seat", early)).andExpect(status().isForbidden());

        next.put("sessionAt", "2027-01-09T19:30:00");
        save(2, next);
        mvc.perform(get("/api/v1/campaign/seats/" + early)).andExpect(jsonPath("$.sessionAt").value(org.hamcrest.Matchers.startsWith("2027-01-09T19:30")));
        at("2027-01-04T06:00");
        mvc.perform(get("/api/v1/campaign/seats/" + early)).andExpect(jsonPath("$.examId").value(exam.toString()));
        mvc.perform(post(start).header("X-Seat", early)).andExpect(status().isOk());
    }

    @Test
    void seatNeedsConsentAndOpensTheWeeklyExamOnlyWithItsTicket() throws Exception {
        UUID exam = privateExam();
        Map<String, Object> week = round("2026-12-28", 5);
        week.put("examId", exam.toString());
        week.put("sessionAt", "2027-01-03T20:00:00");
        week.put("sessionUrl", "https://meet.google.com/abc-defg-hij");
        save(1, week);
        assertFalse(mvc.perform(get("/api/v1/campaign")).andReturn().getResponse().getContentAsString().contains("meet.google.com"));

        Map<String, Object> form = new LinkedHashMap<>(Map.of("name", "Minh Anh", "phone", "+84 901 234 567", "school", "Dĩ An"));
        mvc.perform(json(post("/api/v1/campaign/seats"), form)).andExpect(status().isBadRequest());
        form.put("consent", true);
        JsonNode seat = body(mvc.perform(json(post("/api/v1/campaign/seats"), form)).andExpect(status().isCreated()));
        String id = seat.get("id").asText();
        assertTrue(seat.get("sessionAt").asText().startsWith("2027-01-03T20:00"));
        assertEquals("https://meet.google.com/abc-defg-hij", seat.get("sessionUrl").asText());
        assertEquals(exam.toString(), seat.get("examId").asText());
        assertFalse(seat.toString().contains("0901234567"), "Vé không lộ số điện thoại");

        String start = "/api/v1/guest/exams/" + exam + "/start";
        mvc.perform(post(start)).andExpect(status().isForbidden());
        mvc.perform(post(start).header("X-Seat", UUID.randomUUID().toString())).andExpect(status().isForbidden());
        String attempt = body(mvc.perform(post(start).header("X-Seat", id)).andExpect(status().isOk())).get("submissionId").asText();
        mvc.perform(get("/api/v1/guest/exams/" + exam)).andExpect(status().is4xxClientError());
        JsonNode paper = body(mvc.perform(get("/api/v1/guest/exams/" + exam).header("X-Guest-Attempt", attempt)).andExpect(status().isOk()));
        assertFalse(paper.toString().contains("vi sao dung"), "Đề đang làm không kèm lời giải");
        String question = jdbc.queryForObject("SELECT CAST(q.id AS text) FROM questions q JOIN exam_parts p ON p.id = q.part_id WHERE p.exam_id = ?", String.class, exam);
        mvc.perform(json(post("/api/v1/guest/exams/" + exam + "/submit"), Map.of("submissionId", attempt, "examId", exam.toString(),
                "answers", List.of(Map.of("questionId", question, "selectedOpt", "A")), "partLogs", List.of()))
                .header("X-Guest-Attempt", attempt)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/campaign/seats/" + id)).andExpect(jsonPath("$.examCorrect").value(0)).andExpect(jsonPath("$.examTotal").value(1));
        assertEquals("[1,0,0,0,0]", stats(1).get("examQuestions").get(0).get("picks").toString());

        JsonNode row = body(mvc.perform(get("/api/v1/admin/campaign/seats").header("Authorization", "Bearer " + admin))).get(0);
        assertEquals("0901234567", row.get("phone").asText());
        asAdmin(patch("/api/v1/admin/campaign/seats/" + id), Map.of("attended", true)).andExpect(status().isNoContent());
        JsonNode report = body(mvc.perform(get("/api/v1/admin/campaign/report").header("Authorization", "Bearer " + admin))).get(0);
        assertEquals(1, report.get("seats").asInt());
        assertEquals(1, report.get("attended").asInt());

        mvc.perform(delete("/api/v1/campaign/seats/" + id)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/campaign/seats/" + id)).andExpect(status().isNotFound());
        mvc.perform(post(start).header("X-Seat", id)).andExpect(status().isForbidden());
    }

    @Test
    void questionsForTheTeacherOnlyComeFromStudentsWhoDidTheExercise() throws Exception {
        save(1, round("2026-12-28", 5));
        String device = device();
        Map<String, Object> question = Map.of("week", 1, "device", device, "question", "Khi nào dùng the hả thầy?");
        mvc.perform(json(post("/api/v1/campaign/questions"), question)).andExpect(status().isConflict());
        answer(1, device, "Dĩ An", "CCCCC").andExpect(status().isOk());
        mvc.perform(json(post("/api/v1/campaign/questions"), question)).andExpect(status().isNoContent());
        assertEquals("Khi nào dùng the hả thầy?", stats(1).get("teacherQuestions").get(0).get("question").asText());
    }

    @Test
    void onlyTheAdminEditsAndOnlyCompleteExercisesAreSaved() throws Exception {
        mvc.perform(get("/api/v1/admin/campaign/rounds")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/campaign/seats")).andExpect(status().isUnauthorized());
        mvc.perform(json(put("/api/v1/admin/campaign/rounds/1"), round("2026-12-28", 5))).andExpect(status().isUnauthorized());

        asAdmin(put("/api/v1/admin/campaign/rounds/1"), round("2026-12-28", 41)).andExpect(status().isBadRequest());
        asAdmin(put("/api/v1/admin/campaign/rounds/61"), round("2026-12-28", 5)).andExpect(status().isBadRequest());
        for (Map<String, Object> change : List.<Map<String, Object>>of(Map.of("explanation", " "), Map.of("answer", "E"),
                Map.of("options", List.of("a", "A", "c", "d")), Map.of("passage", "khong-co"))) {
            Map<String, Object> broken = round("2026-12-28", 5);
            question(broken, 2).putAll(change);
            asAdmin(put("/api/v1/admin/campaign/rounds/1"), broken).andExpect(status().isBadRequest());
        }
        Map<String, Object> week = round("2026-12-28", 5);
        week.put("videoUrl", "https://tiktok.com.example.org/x");
        asAdmin(put("/api/v1/admin/campaign/rounds/1"), week).andExpect(status().isBadRequest());
        week.put("videoUrl", "https://www.tiktok.com/@ice.english2/video/1");
        question(week, 0).put("passage", "bai-1");
        week.put("passages", Map.of("bai-1", "A short text.", "thua", "Không câu nào dùng"));
        asAdmin(put("/api/v1/admin/campaign/rounds/1"), week).andExpect(status().isOk()).andExpect(jsonPath("$.passages.length()").value(1));

        answer(1, "ngan", "Dĩ An", "CCCCC").andExpect(status().isBadRequest());
        answer(1, device(), "Dĩ An", "CCCCE").andExpect(status().isBadRequest());
        answer(1, device(), "Dĩ An", "CCCCCC").andExpect(status().isBadRequest());
        answer(9, device(), "Dĩ An", "CCCCC").andExpect(status().isNotFound());

        answer(1, device(), "Dĩ An", "CCCCC").andExpect(status().isOk());
        asAdmin(put("/api/v1/admin/campaign/rounds/1"), round("2026-12-28", 6)).andExpect(status().isConflict());
        question(week, 0).put("answer", "A");
        save(1, week);
        assertEquals(4, jdbc.queryForObject("SELECT correct FROM campaign_entries", Integer.class), "Sửa đáp án thì chấm lại");
        mvc.perform(delete("/api/v1/admin/campaign/rounds/1").header("Authorization", "Bearer " + admin)).andExpect(status().isConflict());
    }

    @Test
    void importFillsTheCalendarWithoutTouchingApprovedWeeks() throws Exception {
        save(1, round("2026-12-28", 5));
        Map<String, Object> changed = round("2026-12-28", 5);
        changed.put("week", 1);
        changed.put("title", "Bị ghi đè");
        Map<String, Object> next = round("2027-02-01", 0);
        next.put("week", 6);
        next.put("noSession", true);
        asAdmin(post("/api/v1/admin/campaign/import"), List.of(changed, next)).andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(1)).andExpect(jsonPath("$.skipped").value(1));
        JsonNode rounds = body(mvc.perform(get("/api/v1/admin/campaign/rounds").header("Authorization", "Bearer " + admin)));
        assertEquals("Mai thi luôn thì sao?", rounds.get(1).get("title").asText());
        assertTrue(rounds.get(0).get("sessionAt").isNull());
        assertFalse(rounds.get(0).get("published").asBoolean(), "Nhập từ tệp luôn là bản nháp, chờ ICE duyệt");
    }

    @Test
    void adminTurnsTheCampaignOffAndChangesSchools() throws Exception {
        asAdmin(put("/api/v1/admin/site"), Map.of("info", Map.of("campaign", Map.of("off", true, "schools",
                List.of("Dĩ An", "Dĩ An", " Bình Phú "), "lessonVideo", "https://youtu.be/abc")))).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/campaign")).andExpect(jsonPath("$.on").value(false))
                .andExpect(jsonPath("$.schools.length()").value(2)).andExpect(jsonPath("$.schools[1]").value("Bình Phú"));
    }

    /* ── Tiện ích ── */

    private static void at(String localTime) {
        NOW.set(LocalDateTime.parse(localTime));
    }

    private static String device() {
        return UUID.randomUUID().toString();
    }

    /** Mọi câu đều có đáp án đúng là C. */
    private static Map<String, Object> round(String opensOn, int questions) {
        Map<String, Object> round = new LinkedHashMap<>();
        round.put("opensOn", opensOn);
        round.put("title", "Mai thi luôn thì sao?");
        round.put("topic", "Advise + V-ing");
        round.put("source", "Đề thử");
        round.put("minutes", 10);
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < questions; i++) {
            list.add(new LinkedHashMap<>(Map.of("type", "CLOZE_TEST", "text", "Câu " + i, "options", List.of("a", "b", "c", "d"),
                    "answer", "C", "explanation", "Vì C đúng.")));
        }
        round.put("questions", list);
        round.put("published", true);
        return round;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> question(Map<String, Object> round, int index) {
        return ((List<Map<String, Object>>) round.get("questions")).get(index);
    }

    private void entries(int week, String school, int count) {
        for (int i = 0; i < count; i++) {
            jdbc.update("INSERT INTO campaign_entries (week, participant, school, answers, answered, correct, seconds, created_at) "
                    + "VALUES (?, ?, ?, 'CCCCC', 5, 5, 60, ?)", week, device(), school, NOW.get());
        }
    }

    private UUID privateExam() {
        UUID exam = UUID.randomUUID();
        UUID part = UUID.randomUUID();
        jdbc.update("INSERT INTO exams (id, is_answers_revealed, created_at, duration_minutes, exam_type, guest_accessible, shuffle_parts, status, title) "
                + "VALUES (?, true, now(), 50, 'MOCK', false, false, 'PUBLISHED', 'Đề của tuần')", exam);
        jdbc.update("INSERT INTO exam_parts (id, created_at, fixed_position, order_index, part_name, part_type, exam_id) "
                + "VALUES (?, now(), false, 1, 'Phần 1', 'CLOZE_TEST', ?)", part, exam);
        jdbc.update("INSERT INTO questions (id, content, correct_opt, created_at, explanation, opt_a, opt_b, opt_c, opt_d, order_index, part_id) "
                + "VALUES (?, 'She ____ home.', 'B', now(), 'vi sao dung', 'go', 'goes', 'going', 'gone', 1, ?)", UUID.randomUUID(), part);
        return exam;
    }

    private CampaignDtos.Board board() {
        service.evictView();
        return service.view().current().board();
    }

    private void save(int week, Map<String, Object> round) throws Exception {
        asAdmin(put("/api/v1/admin/campaign/rounds/" + week), round).andExpect(status().isOk());
    }

    private JsonNode stats(int week) throws Exception {
        return body(mvc.perform(get("/api/v1/admin/campaign/rounds/" + week + "/stats").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ResultActions answer(int week, String device, String school, String answers) throws Exception {
        return mvc.perform(json(post("/api/v1/campaign/entries"),
                Map.of("week", week, "device", device, "school", school, "answers", answers, "seconds", 200)));
    }

    private ResultActions asAdmin(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return mvc.perform(json(request, body).header("Authorization", "Bearer " + admin));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType("application/json").content(mapper.writeValueAsString(body));
    }
}
