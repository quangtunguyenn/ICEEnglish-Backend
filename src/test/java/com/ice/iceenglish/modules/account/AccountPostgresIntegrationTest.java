package com.ice.iceenglish.modules.account;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ice.iceenglish.core.mail.Mailer;
import com.ice.iceenglish.modules.account.AccountLink.Purpose;
import com.ice.iceenglish.modules.site.MaintenanceJob;
import com.ice.iceenglish.modules.study.WeeklyEmailJob;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Chạy như bản thật: database tạo từ deploy/schema.sql, Flyway nâng cấp từ V21, Hibernate kiểm tra khớp bảng.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true", "spring.flyway.baseline-on-migrate=true", "spring.flyway.baseline-version=20",
        "spring.flyway.placeholder-replacement=false", "spring.jpa.hibernate.ddl-auto=validate",
        "app.payment.sepay-api-key=bank-secret" })
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "STUDENT_TEST_DB_URL", matches = ".+")
class AccountPostgresIntegrationTest {

    private static final String SCHEMA = "account_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final List<String> OUTBOX = new CopyOnWriteArrayList<>();
    private static final Pattern LINK = Pattern.compile("/(?:kich-hoat|xac-nhan-email|tat-thu)#([A-Za-z0-9_.-]+)");
    private static final String CLIENT_ID = "123-abc.apps.googleusercontent.com";
    private static JdbcTemplate root;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private AccountLinks links;
    @Autowired private MaintenanceJob maintenance;
    @Autowired private WeeklyEmailJob weekly;
    @MockitoBean private GoogleTokenVerifier google;
    private final ObjectMapper mapper = new ObjectMapper();

    @TestConfiguration
    static class CapturedMail {
        @Bean
        @Primary
        Mailer testMailer() {
            return new Mailer(new ObjectMapper(), "test-key", "ICE <hoc@iceenglish.vn>", "", 1_000) {
                @Override
                protected void deliver(String json) {
                    OUTBOX.add(json);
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
    void emptyOutbox() {
        OUTBOX.clear();
    }

    @Test
    void migrationLoadsStarterContentSoTheSiteIsNotEmpty() throws Exception {
        assertEquals(List.of("21", "22", "23", "24"), jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE type = 'SQL' ORDER BY installed_rank", String.class));
        mvc.perform(get("/api/v1/guest/exams").param("mode", "MOCK")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].totalQuestions").value(40)).andExpect(jsonPath("$[0].accessible").value(true));
        mvc.perform(get("/api/v1/guest/exams").param("mode", "GENERAL_EXAM")).andExpect(jsonPath("$[0].totalQuestions").value(40));
        mvc.perform(get("/api/v1/guest/reading-blogs")).andExpect(status().isOk());
    }

    @Test
    void memberSignsUpLogsInWithEmailAndCannotOpenPaidContent() throws Exception {
        String email = newEmail();
        String token = register("Nguyễn Văn An", "  " + email.toUpperCase() + " ", "mat-khau-1");
        send(get("/api/v1/auth/profile"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MEMBER")).andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.emailVerified").value(false)).andExpect(jsonPath("$.hasPassword").value(true))
                .andExpect(jsonPath("$.googleSub").doesNotExist()).andExpect(jsonPath("$.passwordHash").doesNotExist());
        for (String path : List.of("/api/v1/exams", "/api/v1/videos/titles", "/api/v1/reading-blogs",
                "/api/v1/submissions/progress", "/api/v1/vocabularies/favorites", "/api/v1/admin/students",
                "/api/v1/admin/accounts", "/api/v1/admin/site", "/api/v1/consultation-requests")) {
            send(get(path), token).andExpect(status().isForbidden());
        }
        send(get("/api/v1/guest/exams").param("mode", "MOCK"), token).andExpect(status().isOk());

        login(email, "mat-khau-1").andExpect(status().isOk());
        login(email.toUpperCase(), "mat-khau-1").andExpect(status().isOk());
        login(email, "sai-mat-khau").andExpect(status().isUnauthorized());
        post("/api/v1/auth/register", Map.of("fullName", "Người Khác", "email", email, "password", "mat-khau-2"), null)
                .andExpect(status().isConflict());
        for (Map<String, String> invalid : List.of(
                Map.of("fullName", "A", "email", newEmail(), "password", "mat-khau-1"),
                Map.of("fullName", "<b>An</b>", "email", newEmail(), "password", "mat-khau-1"),
                Map.of("fullName", "An Nguyễn", "email", "khong-phai-email", "password", "mat-khau-1"),
                Map.of("fullName", "An Nguyễn", "email", newEmail(), "password", "ngan"))) {
            post("/api/v1/auth/register", invalid, null).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").isNotEmpty());
        }

        // Thư chào mừng có đường dẫn xác nhận dùng đúng một lần.
        String verify = linkIn(OUTBOX.get(0));
        post("/api/v1/auth/verify-email", Map.of("token", verify), null).andExpect(status().isNoContent());
        post("/api/v1/auth/verify-email", Map.of("token", verify), null).andExpect(status().isGone());
        send(get("/api/v1/auth/profile"), token).andExpect(jsonPath("$.emailVerified").value(true));
    }

    @Test
    void forgottenPasswordIsResetOnceAndOldSessionsStop() throws Exception {
        String email = newEmail();
        String oldToken = register("Trần Bình", email, "mat-khau-cu");
        jdbc.update("UPDATE users SET created_at = created_at - interval '1 day' WHERE email = ?", email);
        OUTBOX.clear();
        post("/api/v1/auth/forgot-password", Map.of("email", newEmail()), null).andExpect(status().isAccepted());
        assertTrue(OUTBOX.isEmpty(), "Không gửi thư cho email chưa có tài khoản, nhưng trả lời như nhau");
        post("/api/v1/auth/forgot-password", Map.of("email", email), null).andExpect(status().isAccepted());
        String first = linkIn(OUTBOX.get(0));
        post("/api/v1/auth/forgot-password", Map.of("email", email), null).andExpect(status().isAccepted());
        String second = linkIn(OUTBOX.get(1));
        post("/api/v1/auth/links/inspect", Map.of("token", first), null).andExpect(status().isGone());
        post("/api/v1/auth/links/inspect", Map.of("token", second), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("RESET")).andExpect(jsonPath("$.fullName").value("Trần Bình"));
        // Token trong JWT chỉ chính xác tới giây nên đợi sang giây khác mới phân biệt được phiên cũ và mới.
        Thread.sleep(1_100);
        String fresh = json(post("/api/v1/auth/links/use", Map.of("token", second, "password", "mat-khau-moi"), null)
                .andExpect(status().isOk())).get("token").asText();
        post("/api/v1/auth/links/use", Map.of("token", second, "password", "mat-khau-khac"), null).andExpect(status().isGone());
        send(get("/api/v1/auth/profile"), oldToken).andExpect(status().isUnauthorized());
        send(get("/api/v1/auth/profile"), fresh).andExpect(status().isOk()).andExpect(jsonPath("$.emailVerified").value(true));
        login(email, "mat-khau-cu").andExpect(status().isUnauthorized());
        login(email, "mat-khau-moi").andExpect(status().isOk());
    }

    @Test
    void googleSignInCreatesLinksAndNeverHandsOverSomeoneElsesAccount() throws Exception {
        String admin = token("ADMIN");
        when(google.verify(any(), any())).thenThrow(new AssertionError("Chưa bật thì không được gọi"));
        post("/api/v1/auth/google", Map.of("credential", "x"), null).andExpect(status().isNotFound());
        send(put("/api/v1/admin/site").content("{\"info\":{\"googleClientId\":\"" + CLIENT_ID + "\"}}"), admin)
                .andExpect(status().isNoContent());

        String fresh = newEmail();
        googleReturns("sub-new", fresh, "Lê Chi");
        JsonNode created = json(post("/api/v1/auth/google", Map.of("credential", "x"), null).andExpect(status().isOk()));
        assertTrue(created.get("created").asBoolean());
        assertEquals("MEMBER", created.get("role").asText());
        assertFalse(json(post("/api/v1/auth/google", Map.of("credential", "x"), null)).get("created").asBoolean());
        login(fresh, "bat-ky-gi").andExpect(status().isUnauthorized());

        // Người lạ đăng ký trước bằng email của mình: mật khẩu của họ mất hiệu lực khi chủ email vào bằng Google.
        String squatted = newEmail();
        String squatter = register("Kẻ Lạ", squatted, "mat-khau-la");
        Thread.sleep(1_100);
        googleReturns("sub-owner", squatted, "Chủ Email");
        assertFalse(json(post("/api/v1/auth/google", Map.of("credential", "x"), null).andExpect(status().isOk())).get("created").asBoolean());
        send(get("/api/v1/auth/profile"), squatter).andExpect(status().isUnauthorized());
        login(squatted, "mat-khau-la").andExpect(status().isUnauthorized());

        // Học viên gõ nhầm email của người khác: chủ email không vào được tài khoản học viên.
        String mistyped = newEmail();
        User student = users.save(User.builder().username("hv-" + UUID.randomUUID()).role("STUDENT").fullName("Học Viên")
                .passwordHash(encoder.encode("mat-khau-hv")).email(mistyped).build());
        googleReturns("sub-stranger", mistyped, "Người Dưng");
        JsonNode stranger = json(post("/api/v1/auth/google", Map.of("credential", "x"), null).andExpect(status().isOk()));
        assertEquals("MEMBER", stranger.get("role").asText());
        assertTrue(stranger.get("created").asBoolean());
        assertNull(users.findById(student.getId()).orElseThrow().getEmail());
    }

    @Test
    void studyDataSyncsAcrossDevicesAndParentsSeeOnlyTheReport() throws Exception {
        String email = newEmail();
        String token = register("Phạm Thu Hà", email, "mat-khau-1");
        send(get("/api/v1/account/study"), token).andExpect(content().json("{}"));
        String progress = "{\"history\":{\"a1\":{\"title\":\"Đề 1\",\"score\":6.25,\"at\":1767000000000}},"
                + "\"days\":{\"2026-12-27\":{\"e\":1}},\"goal\":{\"current\":5,\"target\":8}}";
        send(put("/api/v1/account/study/progress").content(progress), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        // Máy thứ hai chưa biết bản này: nhận lại bản đang có để gộp, không ghi đè.
        send(put("/api/v1/account/study/progress").content("{\"history\":{}}"), token).andExpect(status().isConflict())
                .andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.data.history.a1.score").value(6.25));
        send(put("/api/v1/account/study/progress?base=1").content(progress), token).andExpect(jsonPath("$.version").value(2));
        send(put("/api/v1/account/study/words").content(
                "{\"items\":{\"resilient\":{\"w\":\"resilient\",\"due\":1},\"old\":{\"w\":\"old\",\"del\":1}}}"), token)
                .andExpect(status().isOk());
        send(get("/api/v1/account/study"), token).andExpect(jsonPath("$.progress.version").value(2))
                .andExpect(jsonPath("$.words.data.items.resilient.w").value("resilient"));
        send(put("/api/v1/account/study/unknown").content("{}"), token).andExpect(status().isNotFound());
        send(put("/api/v1/account/study/words?base=1").content("[1]"), token).andExpect(status().isBadRequest());
        send(put("/api/v1/account/study/words?base=1").content("{broken"), token).andExpect(status().isBadRequest());

        String report = json(send(MockMvcRequest.post("/api/v1/account/report-link"), token)).get("token").asText();
        assertEquals(report, json(send(MockMvcRequest.post("/api/v1/account/report-link"), token)).get("token").asText());
        String shown = mvc.perform(get("/api/v1/reports/" + report)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Hà")).andExpect(jsonPath("$.words").value(1))
                .andExpect(jsonPath("$.history.a1.score").value(6.25)).andExpect(jsonPath("$.goal.target").value(8))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(shown.contains(email));
        send(delete("/api/v1/account/report-link"), token).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/reports/" + report)).andExpect(status().isNotFound());

        String admin = token("ADMIN");
        send(get("/api/v1/admin/accounts").param("keyword", "thu ha"), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fullName").value("Phạm Thu Hà")).andExpect(jsonPath("$[0].examCount").value(1))
                .andExpect(jsonPath("$[0].bestScore").value(6.25)).andExpect(jsonPath("$[0].targetScore").value(8.0))
                .andExpect(jsonPath("$[0].savedWords").value(1));

        // Thư tuần chỉ gửi khi đã bật và đã xác nhận email, tắt được bằng một lần bấm trong thư.
        OUTBOX.clear();
        send(patch("/api/v1/account").content("{\"weeklyEmail\":true,\"phone\":\"+84 901 234 567\"}"), token)
                .andExpect(status().isNoContent());
        weekly.run();
        assertTrue(OUTBOX.isEmpty());
        jdbc.update("UPDATE users SET email_verified = true WHERE email = ?", email);
        weekly.run();
        assertEquals(1, OUTBOX.size());
        assertTrue(OUTBOX.get(0).contains("List-Unsubscribe"));
        Matcher matcher = Pattern.compile("tat-thu#([0-9a-f-]+\\.[A-Za-z0-9_-]+)").matcher(OUTBOX.get(0));
        assertTrue(matcher.find());
        post("/api/v1/auth/unsubscribe", Map.of("token", matcher.group(1) + "x"), null).andExpect(status().isBadRequest());
        post("/api/v1/auth/unsubscribe", Map.of("token", matcher.group(1)), null).andExpect(status().isNoContent());
        send(get("/api/v1/auth/profile"), token).andExpect(jsonPath("$.weeklyEmail").value(false))
                .andExpect(jsonPath("$.phone").value("0901234567"));

        send(delete("/api/v1/account"), token).andExpect(status().isNoContent());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM study_docs d JOIN users u ON u.id = d.user_id WHERE u.email = ?",
                Integer.class, email));
        send(get("/api/v1/auth/profile"), token).andExpect(status().isUnauthorized());
    }

    @Test
    void enrollmentOpensAStudentAccountOnce() throws Exception {
        String admin = token("ADMIN");
        send(put("/api/v1/admin/site").content("""
                {"info":{"bank":{"bin":"970436","name":"Vietcombank","accountNumber":"0123 456 789","accountName":"ICE ENGLISH"},
                "zalo":"0356 002 416","notifyEmail":"ice@example.com"}}"""), admin).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/site")).andExpect(status().isOk())
                .andExpect(jsonPath("$.info.bank.accountNumber").value("0123456789"))
                .andExpect(jsonPath("$.info.zalo").value("https://zalo.me/0356002416"))
                .andExpect(jsonPath("$.info.notifyEmail").value(org.hamcrest.Matchers.nullValue()));

        String email = newEmail();
        Map<String, String> form = Map.of("fullName", "Võ Minh Khôi", "phone", "0909 111 222", "email", email);
        JsonNode order = json(post("/api/v1/enrollments", form, null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(699000)).andExpect(jsonPath("$.status").value("PENDING")));
        String id = order.get("id").asText();
        String code = order.get("code").asText();
        assertTrue(OUTBOX.stream().anyMatch(mail -> mail.contains(email) && mail.contains(code) && mail.contains("0123456789")));
        assertEquals(id, json(post("/api/v1/enrollments", form, null)).get("id").asText(), "Gửi lại vẫn là đơn cũ");
        post("/api/v1/enrollments/" + id + "/activation", Map.of(), null).andExpect(status().isConflict());
        post("/api/v1/enrollments/" + id + "/claim", Map.of(), null).andExpect(jsonPath("$.status").value("CLAIMED"));

        // Ngân hàng báo có: sai khóa bị từ chối, thiếu tiền không mở, đủ tiền mở đúng một tài khoản dù báo hai lần.
        String shortPayment = "{\"id\":11,\"content\":\"" + code + "\",\"transferType\":\"in\",\"transferAmount\":99000}";
        String fullPayment = "{\"id\":12,\"content\":\"MBVCB.123." + code + " CT tu 0123\",\"transferType\":\"in\",\"transferAmount\":699000}";
        mvc.perform(MockMvcRequest.post("/api/v1/payments/sepay").contentType("application/json").content(fullPayment)
                .header("Authorization", "Apikey sai")).andExpect(status().isUnauthorized());
        for (String payment : List.of(shortPayment, fullPayment, fullPayment)) {
            mvc.perform(MockMvcRequest.post("/api/v1/payments/sepay").contentType("application/json").content(payment)
                    .header("Authorization", "Apikey bank-secret")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }
        mvc.perform(get("/api/v1/enrollments/" + id)).andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.needsActivation").value(true)).andExpect(jsonPath("$.phone").doesNotExist());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM users WHERE phone = '0909111222'", Integer.class));

        String activation = json(post("/api/v1/enrollments/" + id + "/activation", Map.of(), null).andExpect(status().isOk()))
                .get("token").asText();
        post("/api/v1/auth/links/inspect", Map.of("token", activation), null)
                .andExpect(jsonPath("$.purpose").value("ACTIVATE")).andExpect(jsonPath("$.suggestedUsername").value("0909111222"));
        String student = json(post("/api/v1/auth/links/use",
                Map.of("token", activation, "username", "0909111222", "password", "hoc-ice-2027"), null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("STUDENT"))).get("token").asText();
        send(get("/api/v1/submissions/progress"), student).andExpect(status().isOk());
        send(get("/api/v1/auth/profile"), student).andExpect(jsonPath("$.studentIrn").value(org.hamcrest.Matchers.startsWith("ICE20")))
                .andExpect(jsonPath("$.passwordMock").isNotEmpty());
        login("0909.111.222", "hoc-ice-2027").andExpect(status().isOk());
        mvc.perform(get("/api/v1/enrollments/" + id)).andExpect(jsonPath("$.needsActivation").value(false));

        // Tài khoản miễn phí ghi danh thì được nâng lên học viên, giữ nguyên dữ liệu và phiên đăng nhập.
        String memberEmail = newEmail();
        String member = register("Đỗ Lan", memberEmail, "mat-khau-1");
        String memberOrder = json(send(MockMvcRequest.post("/api/v1/enrollments")
                .content("{\"fullName\":\"Đỗ Lan\",\"phone\":\"0909333444\"}"), member).andExpect(status().isCreated())).get("id").asText();
        send(MockMvcRequest.post("/api/v1/admin/enrollments/" + memberOrder + "/confirm"), member).andExpect(status().isForbidden());
        send(MockMvcRequest.post("/api/v1/admin/enrollments/" + memberOrder + "/confirm"), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.enrollment.status").value("PAID")).andExpect(jsonPath("$.link").value(org.hamcrest.Matchers.nullValue()));
        assertEquals("STUDENT", users.findByEmail(memberEmail).orElseThrow().getRole());
        send(MockMvcRequest.post("/api/v1/admin/enrollments/" + memberOrder + "/cancel"), admin).andExpect(status().isConflict());
        send(MockMvcRequest.post("/api/v1/enrollments").content("{\"fullName\":\"Đỗ Lan\",\"phone\":\"0909333444\"}"), member)
                .andExpect(status().isConflict());
        send(delete("/api/v1/account"), json(login(memberEmail, "mat-khau-1"), true)).andExpect(status().isConflict());
    }

    @Test
    void adminInvitesStaffReissuesLinksAndOneTimeLinkCreatesAnAdmin() throws Exception {
        String admin = token("ADMIN");
        JsonNode invited = json(send(MockMvcRequest.post("/api/v1/admin/accounts")
                .content("{\"fullName\":\"Cô Mai\",\"role\":\"TEACHER\"}"), admin).andExpect(status().isCreated()));
        post("/api/v1/auth/links/use", Map.of("token", invited.get("token").asText(), "username", "co-mai", "password", "ngan123"), null)
                .andExpect(status().isBadRequest());
        String teacher = json(post("/api/v1/auth/links/use",
                Map.of("token", invited.get("token").asText(), "username", "Co-Mai", "password", "mat-khau-gv-1"), null)
                .andExpect(jsonPath("$.role").value("TEACHER"))).get("token").asText();
        send(get("/api/v1/consultation-requests"), teacher).andExpect(status().isOk());
        send(get("/api/v1/admin/accounts"), teacher).andExpect(status().isForbidden());
        send(MockMvcRequest.post("/api/v1/admin/accounts").content("{\"fullName\":\"Ai Đó\",\"role\":\"ADMIN\"}"), admin)
                .andExpect(status().isBadRequest());
        String again = json(send(MockMvcRequest.post("/api/v1/admin/accounts/" + invited.get("accountId").asText() + "/link"), admin)
                .andExpect(jsonPath("$.purpose").value("RESET"))).get("token").asText();
        post("/api/v1/auth/links/inspect", Map.of("token", again), null).andExpect(jsonPath("$.minPasswordLength").value(10));
        UUID adminId = users.findByUsername("admin-test").orElseThrow().getId();
        send(MockMvcRequest.post("/api/v1/admin/accounts/" + adminId + "/link"), admin).andExpect(status().isForbidden());

        String setup = links.issue(Purpose.ADMIN_SETUP, null, null, Duration.ofDays(1));
        post("/api/v1/auth/links/use", Map.of("token", setup, "username", "co-mai", "password", "mat-khau-admin"), null)
                .andExpect(status().isConflict());
        post("/api/v1/auth/links/use", Map.of("token", setup, "username", "chu-trang", "password", "mat-khau-admin"), null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"));
        post("/api/v1/auth/links/use", Map.of("token", setup, "username", "ke-khac", "password", "mat-khau-admin"), null)
                .andExpect(status().isGone());
        assertEquals("ADMIN", users.findByUsername("chu-trang").orElseThrow().getRole());
    }

    @Test
    void visitorsAreCountedWithoutBeingIdentifiedAndCleanupKeepsFreshData() throws Exception {
        String admin = token("ADMIN");
        mvc.perform(MockMvcRequest.post("/api/v1/events").contentType("text/plain").content("visit,exam_submitted,ten_la"))
                .andExpect(status().isNoContent());
        send(get("/api/v1/admin/overview").param("days", "7"), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.events.visit").value(1)).andExpect(jsonPath("$.events.ten_la").doesNotExist())
                .andExpect(jsonPath("$.daily.length()").value(7)).andExpect(jsonPath("$.daily[6].visits").value(1));
        maintenance.run();
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_links WHERE purpose = 'ADMIN_SETUP' AND used_at IS NULL",
                Integer.class));

        String photo = "data:image/webp;base64," + java.util.Base64.getEncoder().encodeToString("RIFF0000WEBPVP8 ".getBytes());
        send(put("/api/v1/admin/site/teacher-photo").content("{\"dataUrl\":\"" + photo + "\"}"), admin).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/site/teacher-photo")).andExpect(status().isOk()).andExpect(content().contentType("image/webp"));
        send(put("/api/v1/admin/site/teacher-photo").content("{\"dataUrl\":\"data:text/html;base64,AAAA\"}"), admin)
                .andExpect(status().isBadRequest());
        for (String invalid : List.of("{\"zalo\":\"http://xau.example\"}", "{\"googleClientId\":\"abc\"}",
                "{\"bank\":{\"accountNumber\":\"123456\"}}")) {
            send(put("/api/v1/admin/site").content("{\"info\":" + invalid + "}"), admin).andExpect(status().isBadRequest());
        }
    }

    /** Tránh trùng tên với hàm post(...) tiện dụng bên dưới. */
    private static final class MockMvcRequest {
        static MockHttpServletRequestBuilder post(String path) {
            return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path);
        }
    }

    private void googleReturns(String subject, String email, String name) {
        org.mockito.Mockito.reset(google);
        when(google.verify(any(), eq(CLIENT_ID))).thenReturn(new GoogleTokenVerifier.Identity(subject, email, name));
    }

    private String register(String name, String email, String password) throws Exception {
        return json(post("/api/v1/auth/register", Map.of("fullName", name, "email", email, "password", password), null)
                .andExpect(status().isCreated())).get("token").asText();
    }

    private String token(String role) throws Exception {
        String username = role.toLowerCase() + "-test";
        if (!users.existsByUsername(username)) {
            users.save(User.builder().username(username).role(role).fullName("Người Thử").passwordHash(encoder.encode("mat-khau-thu")).build());
        }
        return json(login(username, "mat-khau-thu").andExpect(status().isOk()), true);
    }

    private ResultActions login(String username, String password) throws Exception {
        return post("/api/v1/auth/login", Map.of("username", username, "password", password), null);
    }

    private ResultActions post(String path, Map<String, String> body, String token) throws Exception {
        return send(MockMvcRequest.post(path).content(mapper.writeValueAsString(body)), token);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token) throws Exception {
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request.contentType("application/json").characterEncoding(StandardCharsets.UTF_8));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static String json(ResultActions result, boolean plainText) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String linkIn(String mail) {
        Matcher matcher = LINK.matcher(mail);
        assertTrue(matcher.find(), mail);
        return matcher.group(1);
    }

    private static String newEmail() {
        return "u" + UUID.randomUUID().toString().substring(0, 12) + "@example.com";
    }
}
