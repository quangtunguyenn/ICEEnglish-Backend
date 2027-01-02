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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
        "app.payment.sepay-api-key=bank-secret", "app.images.cloud-name=ice-anh", "app.images.api-key=123456",
        "app.images.api-secret=bi-mat" })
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
        assertEquals(List.of("21", "22", "23", "24", "25", "26", "27", "28"), jdbc.queryForList(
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
        // Ảnh đại diện chỉ nhận nhân vật có sẵn; để trống là bỏ chọn.
        send(patch("/api/v1/account").content("{\"avatar\":\"https://evil.example/a.png\"}"), token).andExpect(status().isBadRequest());
        send(patch("/api/v1/account").content("{\"avatar\":\"tri\"}"), token).andExpect(status().isNoContent());
        send(get("/api/v1/auth/profile"), token).andExpect(jsonPath("$.avatar").value("tri"));
        send(patch("/api/v1/account").content("{\"avatar\":\"\"}"), token).andExpect(status().isNoContent());
        send(get("/api/v1/auth/profile"), token).andExpect(jsonPath("$.avatar").value(org.hamcrest.Matchers.nullValue()));

        send(get("/api/v1/auth/profile"), token).andExpect(jsonPath("$.weeklyEmail").value(false))
                .andExpect(jsonPath("$.phone").value("0901234567"));

        send(delete("/api/v1/account"), token).andExpect(status().isNoContent());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM study_docs d JOIN users u ON u.id = d.user_id WHERE u.email = ?",
                Integer.class, email));
        send(get("/api/v1/auth/profile"), token).andExpect(status().isUnauthorized());
    }

    @Test
    void imagesFromTheStoreReplaceTheTeacherPhotoAndReadingCover() throws Exception {
        String admin = token("ADMIN");
        for (String role : List.of("MEMBER", "STUDENT", "TEACHER")) {
            post("/api/v1/admin/images/ticket", Map.of("fileName", "a.png"), token(role)).andExpect(status().isForbidden());
        }
        post("/api/v1/admin/images/ticket", Map.of("fileName", "Cô Mai.jpg"), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.fields.public_id").value(org.hamcrest.Matchers.containsString("-co-mai-")))
                .andExpect(jsonPath("$.fields.api_key").value("123456"));

        String id = "ice/8233-co-mai";
        String url = "https://res.cloudinary.com/ice-anh/image/upload/v1/" + id + ".webp";
        byte[] webp = "RIFF0000WEBP1234".getBytes(StandardCharsets.US_ASCII);
        String photo = "/api/v1/admin/site/teacher-photo";
        String dataUrl = "data:image/webp;base64," + java.util.Base64.getEncoder().encodeToString(webp);
        send(put(photo).content(mapper.writeValueAsString(Map.of("dataUrl", dataUrl))), admin).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/site/teacher-photo")).andExpect(status().isOk());
        send(put(photo).content(mapper.writeValueAsString(Map.of("url", "https://evil.example/a.webp"))), admin)
                .andExpect(status().isBadRequest());
        send(put(photo).content(mapper.writeValueAsString(Map.of("url", url))), admin).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/site")).andExpect(jsonPath("$.teacherPhotoUrl").value(url))
                .andExpect(jsonPath("$.teacherPhotoVersion").doesNotExist()).andExpect(jsonPath("$.services.images").value(true));

        UUID blog = jdbc.queryForObject("SELECT id FROM reading_blogs WHERE guest_accessible ORDER BY title LIMIT 1", UUID.class);
        String cover = "/api/v1/admin/reading-blogs/" + blog + "/cover";
        mvc.perform(get("/api/v1/guest/reading-blogs/" + blog)).andExpect(status().isOk());
        send(put(cover).content(mapper.writeValueAsString(Map.of("url", url))), admin).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/guest/reading-blogs/" + blog)).andExpect(jsonPath("$.blog.coverImageUrl").value(url));
        send(put(cover.replace(blog.toString(), UUID.randomUUID().toString())).content("{}"), admin).andExpect(status().isNotFound());

        send(delete("/api/v1/admin/images").param("id", id), admin).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("ảnh giảng viên, bài đọc hiểu")));
        send(put(cover).content("{}"), admin).andExpect(status().isNoContent());
        send(put(photo).content("{}"), admin).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/site")).andExpect(jsonPath("$.teacherPhotoUrl").doesNotExist());
        send(delete("/api/v1/admin/images").param("id", "sample"), admin).andExpect(status().isBadRequest());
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
        // Bạn cùng lớp biết tên và số điện thoại cũng không mở lại được đơn này hay đổi email của nó.
        JsonNode stranger = json(post("/api/v1/enrollments", Map.of("fullName", "võ minh khôi", "phone", "0909111222",
                "email", newEmail()), null).andExpect(status().isCreated()));
        assertNotEquals(id, stranger.get("id").asText());
        assertNotEquals(code, stranger.get("code").asText());
        assertEquals(email, jdbc.queryForObject("SELECT email FROM enrollments WHERE code = ?", String.class, code));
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
        assertEquals(memberOrder, json(send(MockMvcRequest.post("/api/v1/enrollments")
                .content("{\"fullName\":\"Đỗ Lan\",\"phone\":\"0909333444\"}"), member)).get("id").asText(), "Gửi lại vẫn là đơn cũ");
        send(MockMvcRequest.post("/api/v1/admin/enrollments/" + memberOrder + "/confirm"), member).andExpect(status().isForbidden());
        send(MockMvcRequest.post("/api/v1/admin/enrollments/" + memberOrder + "/confirm"), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.enrollment.status").value("PAID")).andExpect(jsonPath("$.link").value(org.hamcrest.Matchers.nullValue()));
        assertEquals("STUDENT", users.findByEmail(memberEmail).orElseThrow().getRole());
        assertTrue(OUTBOX.get(OUTBOX.size() - 1).contains("/xac-nhan-email#"), "Lên học viên thì nhắc xác nhận email");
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
        mvc.perform(MockMvcRequest.post("/api/v1/events").contentType("text/plain").content("visit,exam_submitted,reading_done,ten_la"))
                .andExpect(status().isNoContent());
        send(get("/api/v1/admin/overview").param("days", "7"), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.events.visit").value(1)).andExpect(jsonPath("$.events.reading_done").value(1))
                .andExpect(jsonPath("$.events.ten_la").doesNotExist())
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

    @Test
    void staffWhoTryTheOrderFormKeepTheirRole() throws Exception {
        String admin = token("ADMIN");
        UUID adminId = users.findByUsername("admin-test").orElseThrow().getId();
        String order = order("Chủ Trang", "0911111111", admin).get("id").asText();
        assertNull(jdbc.queryForObject("SELECT user_id FROM enrollments WHERE id = ?::uuid", UUID.class, order));
        // Đơn tạo từ bản trước vẫn có thể đang gắn với tài khoản quản trị.
        jdbc.update("UPDATE enrollments SET user_id = ? WHERE id = ?::uuid", adminId, order);
        confirm(order, admin).andExpect(status().isOk()).andExpect(jsonPath("$.link.purpose").value("ACTIVATE"));
        assertEquals("ADMIN", users.findById(adminId).orElseThrow().getRole());
        assertEquals("STUDENT", jdbc.queryForObject("SELECT role FROM users WHERE phone = '0911111111'", String.class));
        send(patch("/api/v1/admin/accounts/" + adminId + "/role").content("{\"role\":\"STUDENT\"}"), admin)
                .andExpect(status().isBadRequest());
    }

    @Test
    void paymentReportedTwiceAtOnceOpensOneAccount() throws Exception {
        String admin = token("ADMIN");
        JsonNode order = order("Hai Lần", "0944000001", null);
        String lock = "SELECT 1 FROM enrollments WHERE id = '" + order.get("id").asText() + "' FOR UPDATE";
        List<ResultActions> results = whileHolding(lock, null, List.of(
                () -> pay(3001, order.get("code").asText()), () -> pay(3001, order.get("code").asText()),
                () -> confirm(order.get("id").asText(), admin)));
        for (ResultActions result : results) {
            result.andExpect(status().isOk());
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM users WHERE phone = '0944000001'", Integer.class));
    }

    @Test
    void resendingTheFormCannotUndoAPayment() throws Exception {
        String email = newEmail();
        String member = register("Gửi Lại", email, "mat-khau-1");
        String id = order("Gửi Lại", "0944000002", member).get("id").asText();
        String paidMeanwhile = "UPDATE users SET role = 'STUDENT' WHERE email = '" + email + "'; "
                + "UPDATE enrollments SET status = 'PAID', paid_at = now(), payment_ref = 'sepay-3002' WHERE id = '" + id + "'";
        whileHolding("SELECT 1 FROM enrollments WHERE id = '" + id + "' FOR UPDATE", paidMeanwhile,
                List.of(() -> orderForm("Gửi Lại", "0944000002", member))).get(0).andExpect(status().isConflict());
        assertEquals("PAID", jdbc.queryForObject("SELECT status FROM enrollments WHERE id = ?::uuid", String.class, id));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM enrollments WHERE phone = '0944000002'", Integer.class));
    }

    @Test
    void onlyALinkOpenedFromTheMailboxProvesTheAddress() throws Exception {
        String admin = token("ADMIN");
        for (boolean fromMailbox : new boolean[] { false, true }) {
            String email = newEmail();
            String id = json(post("/api/v1/enrollments", Map.of("fullName", "Lê Văn Cường", "phone", "0922222222", "email", email), null)
                    .andExpect(status().isCreated())).get("id").asText();
            OUTBOX.clear();
            JsonNode confirmed = json(confirm(id, admin).andExpect(status().isOk()));
            String mailed = linkIn(OUTBOX.get(0));
            String shown = json(post("/api/v1/enrollments/" + id + "/activation", Map.of(), null)).get("token").asText();
            assertEquals(1, OUTBOX.size(), "Xem đường dẫn trên trang không gửi thêm thư");
            assertNotEquals(mailed, confirmed.get("link").get("token").asText());
            OUTBOX.clear();
            activate(fromMailbox ? mailed : shown).andExpect(status().isOk());
            User student = users.findByEmail(email).orElseThrow();
            assertEquals(fromMailbox, student.getEmailVerified());
            // Chưa chứng minh được thì gửi thư xác nhận; tới khi đó không gửi đường dẫn đặt lại mật khẩu tới địa chỉ này.
            assertEquals(fromMailbox ? 0 : 1, OUTBOX.size());
            String verification = fromMailbox ? null : linkIn(OUTBOX.get(0));
            OUTBOX.clear();
            post("/api/v1/auth/forgot-password", Map.of("email", email), null).andExpect(status().isAccepted());
            assertEquals(fromMailbox ? 1 : 0, OUTBOX.size());
            if (verification != null) {
                post("/api/v1/auth/verify-email", Map.of("token", verification), null).andExpect(status().isNoContent());
                post("/api/v1/auth/forgot-password", Map.of("email", email), null).andExpect(status().isAccepted());
                assertEquals(1, OUTBOX.size());
            }
        }
    }

    @Test
    void ownerOfTheMailboxClosesTheReportOfWhoeverUsedTheirAddress() throws Exception {
        String email = newEmail();
        String squatter = register("Kẻ Lạ", email, "mat-khau-la");
        String report = json(send(MockMvcRequest.post("/api/v1/account/report-link"), squatter)).get("token").asText();
        jdbc.update("UPDATE users SET google_sub = 'sub-squatter' WHERE email = ?", email);
        OUTBOX.clear();
        post("/api/v1/auth/forgot-password", Map.of("email", email), null).andExpect(status().isAccepted());
        post("/api/v1/auth/links/use", Map.of("token", linkIn(OUTBOX.get(0)), "password", "mat-khau-chu"), null).andExpect(status().isOk());
        mvc.perform(get("/api/v1/reports/" + report)).andExpect(status().isNotFound());
        assertNull(users.findByEmail(email).orElseThrow().getGoogleSub());
    }

    @Test
    void parallelFirstGoogleSignInsShareOneAccount() throws Exception {
        String admin = token("ADMIN");
        send(put("/api/v1/admin/site").content("{\"info\":{\"googleClientId\":\"" + CLIENT_ID + "\"}}"), admin)
                .andExpect(status().isNoContent());
        String email = newEmail();
        googleReturns("sub-twice", email, "Bấm Hai Lần");
        String otherTab = "INSERT INTO users (id, username, role, full_name, email, email_verified, google_sub, is_active, weekly_email, created_at) "
                + "VALUES (gen_random_uuid(), 'ice-other-tab', 'MEMBER', 'Bấm Hai Lần', '" + email + "', true, 'sub-twice', true, false, now())";
        ResultActions result = whileHolding(otherTab, null,
                List.of(() -> post("/api/v1/auth/google", Map.of("credential", "x"), null))).get(0);
        result.andExpect(status().isOk()).andExpect(jsonPath("$.created").value(false));
        send(put("/api/v1/admin/site").content("{\"info\":{}}"), admin).andExpect(status().isNoContent());
    }

    @Test
    void oversizedBodiesAreRefusedBeforeTheyAreRead() throws Exception {
        mvc.perform(MockMvcRequest.post("/api/v1/events").contentType("text/plain").content("v".repeat(4 * 1024)))
                .andExpect(status().isNoContent());
        mvc.perform(MockMvcRequest.post("/api/v1/events").contentType("text/plain").content("v".repeat(4 * 1024 + 1)))
                .andExpect(status().isContentTooLarge()).andExpect(jsonPath("$.message").isNotEmpty());
        send(MockMvcRequest.post("/api/v1/auth/login").content(" ".repeat(2 * 1024 * 1024 + 1)), null)
                .andExpect(status().isContentTooLarge());
        // Quản trị viên nạp ảnh lớn vẫn tới được chỗ kiểm tra riêng.
        send(put("/api/v1/admin/site/teacher-photo").content("{\"dataUrl\":\"" + "a".repeat(2 * 1024 * 1024) + "\"}"), token("ADMIN"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void slowRequestsNeverWriteBackAnOldCopyOfTheAccount() throws Exception {
        String email = newEmail();
        String token = register("Đổi Email", email, "mat-khau-cu");
        UUID id = users.findByEmail(email).orElseThrow().getId();
        String lock = "SELECT 1 FROM users WHERE id = '" + id + "' FOR UPDATE";

        // Mở trang (tải hồ sơ) đúng lúc email được xác nhận và học phí được ghi nhận.
        jdbc.update("UPDATE users SET last_seen_at = NULL WHERE id = ?", id);
        whileHolding(lock, "UPDATE users SET email_verified = true, phone = '0909999999' WHERE id = '" + id + "'",
                List.of(() -> send(get("/api/v1/auth/profile"), token))).get(0).andExpect(status().isOk());
        User seen = users.findById(id).orElseThrow();
        assertTrue(seen.getEmailVerified());
        assertEquals("0909999999", seen.getPhone());
        assertNotNull(seen.getLastSeenAt());

        // Chủ tài khoản đặt lại mật khẩu trong lúc phiên cũ đang đổi email hoặc mật khẩu.
        for (Callable<ResultActions> late : List.<Callable<ResultActions>>of(
                () -> post("/api/v1/account/email", Map.of("email", newEmail(), "password", "mat-khau-cu"), token),
                () -> post("/api/v1/account/password", Map.of("currentPassword", "mat-khau-cu", "newPassword", "ke-gian-123"), token))) {
            jdbc.update("UPDATE users SET password_hash = ? WHERE id = ?", encoder.encode("mat-khau-cu"), id);
            String reset = encoder.encode("mat-khau-moi");
            whileHolding(lock, "UPDATE users SET password_hash = '" + reset + "' WHERE id = '" + id + "'", List.of(late))
                    .get(0).andExpect(status().isConflict());
            User after = users.findById(id).orElseThrow();
            assertEquals(reset, after.getPasswordHash());
            assertEquals(email, after.getEmail());
        }
    }

    @Test
    void damagedStudyDataNeverBreaksTheAccountListOrTheReport() throws Exception {
        String admin = token("ADMIN");
        String name = "Đặng Dữ Liệu";
        String token = register(name, newEmail(), "mat-khau-1");
        String report = json(send(MockMvcRequest.post("/api/v1/account/report-link"), token)).get("token").asText();
        for (String[] doc : new String[][] {
                { "progress", "{\"goal\":{\"target\":\"x\"}}" }, { "progress", "{\"goal\":[1]}" }, { "words", "{\"items\":[]}" },
                { "words", "{\"items\":{\"a\":1}}" }, { "progress", "{\"history\":null,\"days\":3}" },
                { "progress", "{\"history\":{\"a\":{\"score\":\"x\",\"at\":{}},\"b\":5,\"c\":{\"score\":1e400}}}" } }) {
            jdbc.update("DELETE FROM study_docs");
            send(put("/api/v1/account/study/" + doc[0]).content(doc[1]), token).andExpect(status().isOk());
            send(get("/api/v1/admin/accounts").param("keyword", "dang du lieu"), admin).andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].fullName").value(name))
                    .andExpect(jsonPath("$[0].bestScore").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$[0].targetScore").value(org.hamcrest.Matchers.nullValue()));
            mvc.perform(get("/api/v1/reports/" + report)).andExpect(status().isOk());
        }
        send(get("/api/v1/admin/accounts").param("keyword", "%"), admin).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void transferNoteMayAlsoNameTheCourse() throws Exception {
        String admin = token("ADMIN");
        send(put("/api/v1/admin/site").content("{\"info\":{\"notifyEmail\":\"ice@example.com\"}}"), admin).andExpect(status().isNoContent());
        JsonNode order = order("Phạm Thị Dung", "0933333333", null);
        pay(5001, "Pham Thi Dung hoc phi ICE Masterclass " + order.get("code").asText()).andExpect(status().isOk());
        mvc.perform(get("/api/v1/enrollments/" + order.get("id").asText())).andExpect(jsonPath("$.status").value("PAID"));
        OUTBOX.clear();
        pay(5002, "hoc phi ICE Masterclass").andExpect(status().isOk());
        assertTrue(OUTBOX.stream().anyMatch(mail -> mail.contains("ice@example.com") && mail.contains("sepay-5002")));
    }

    @Test
    void openOrdersStayVisibleBehindAFloodOfNewerOnes() throws Exception {
        String admin = token("ADMIN");
        String claimed = order("Đã Chuyển", "0944000003", null).get("id").asText();
        String pending = order("Chưa Chuyển", "0944000004", null).get("id").asText();
        post("/api/v1/enrollments/" + claimed + "/claim", Map.of(), null).andExpect(status().isOk());
        jdbc.update("UPDATE enrollments SET created_at = created_at - interval '2 days' WHERE id IN (?::uuid, ?::uuid)", claimed, pending);
        jdbc.update("INSERT INTO enrollments (id, code, full_name, phone, amount, status, created_at) SELECT gen_random_uuid(), "
                + "'FAKE' || n, 'Đơn Ảo', '0900000000', 699000, 'PENDING', now() FROM generate_series(1, 1200) n");
        try {
            JsonNode rows = json(send(get("/api/v1/admin/enrollments"), admin).andExpect(status().isOk()));
            List<String> ids = new ArrayList<>();
            rows.forEach(row -> ids.add(row.get("id").asText()));
            assertEquals("CLAIMED", rows.get(0).get("status").asText());
            assertTrue(ids.contains(claimed));
            assertTrue(ids.contains(pending));
        } finally {
            jdbc.update("DELETE FROM enrollments WHERE code LIKE 'FAKE%'");
        }
    }

    @Test
    void formerStudentWithSubmissionsCanBeDeletedAndRoleChangesApplyAtOnce() throws Exception {
        String admin = token("ADMIN");
        UUID exam = jdbc.queryForObject("SELECT id FROM exams WHERE exam_type = 'GENERAL_EXAM' AND status = 'PUBLISHED' LIMIT 1", UUID.class);
        for (boolean byAdmin : new boolean[] { true, false }) {
            String email = newEmail();
            String token = register("Từng Học", email, "mat-khau-1");
            UUID id = users.findByEmail(email).orElseThrow().getId();
            send(get("/api/v1/submissions/progress"), token).andExpect(status().isForbidden());
            send(patch("/api/v1/admin/accounts/" + id + "/role").content("{\"role\":\"STUDENT\"}"), admin).andExpect(status().isNoContent());
            send(get("/api/v1/submissions/progress"), token).andExpect(status().isOk());
            send(MockMvcRequest.post("/api/v1/submissions/start/" + exam), token).andExpect(status().is2xxSuccessful());
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM submissions WHERE user_id = ?", Integer.class, id));
            send(patch("/api/v1/admin/accounts/" + id + "/role").content("{\"role\":\"MEMBER\"}"), admin).andExpect(status().isNoContent());
            send(get("/api/v1/submissions/progress"), token).andExpect(status().isForbidden());
            send(delete(byAdmin ? "/api/v1/admin/accounts/" + id : "/api/v1/account"), byAdmin ? admin : token)
                    .andExpect(status().isNoContent());
            assertTrue(users.findById(id).isEmpty());
        }
    }

    @Test
    void usernameCannotOccupySomeoneElsesEmail() throws Exception {
        String admin = token("ADMIN");
        String email = newEmail();
        String invited = json(send(MockMvcRequest.post("/api/v1/admin/accounts").content("{\"fullName\":\"Bạn Học\"}"), admin)).get("token").asText();
        post("/api/v1/auth/links/use", Map.of("token", invited, "username", email, "password", "mat-khau-1"), null)
                .andExpect(status().isBadRequest());
        // Tài khoản cũ còn mang email làm tên đăng nhập: chủ email vẫn đăng ký và đăng nhập được.
        users.save(User.builder().username(email).role("STUDENT").fullName("Người Cũ").passwordHash(encoder.encode("mat-khau-cu")).build());
        login(email, "mat-khau-cu").andExpect(status().isOk());
        String owner = register("Chủ Email", email, "mat-khau-chu");
        login(email, "mat-khau-chu").andExpect(status().isOk());
        login(email, "mat-khau-cu").andExpect(status().isUnauthorized());
        send(get("/api/v1/auth/profile"), owner).andExpect(jsonPath("$.username").value(org.hamcrest.Matchers.startsWith("ice-")))
                .andExpect(jsonPath("$.email").value(email));
    }

    @Test
    void simultaneousPaymentsGetDifferentCandidateNumbers() throws Exception {
        String admin = token("ADMIN");
        List<Callable<ResultActions>> confirmations = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String id = order("Cùng Lúc", "094400010" + i, null).get("id").asText();
            confirmations.add(() -> confirm(id, admin));
        }
        for (ResultActions result : together(confirmations)) {
            result.andExpect(status().isOk());
        }
        assertEquals(6, jdbc.queryForObject(
                "SELECT count(DISTINCT student_irn) FROM users WHERE full_name = 'Cùng Lúc'", Integer.class));
    }

    /**
     * Giữ khóa bằng một kết nối riêng, chờ các request đều phải đợi khóa đó, chạy {@code meanwhile} rồi mới nhả. Nhờ vậy
     * các tình huống chạy đua luôn xảy ra đúng thứ tự thay vì trông vào may rủi.
     */
    private List<ResultActions> whileHolding(String lock, String meanwhile, List<Callable<ResultActions>> requests) throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(requests.size());
        String url = System.getenv("STUDENT_TEST_DB_URL");
        try (Connection holder = DriverManager.getConnection(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA,
                System.getenv("STUDENT_TEST_DB_USER"), System.getenv("STUDENT_TEST_DB_PASSWORD"));
                Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute(lock);
            int pid = holder.unwrap(org.postgresql.PGConnection.class).getBackendPID();
            List<Future<ResultActions>> running = requests.stream().map(threads::submit).toList();
            // Chờ nối đuôi: người đợi sau đứng sau người đợi trước, nên đếm mọi kết nối đang chờ khóa trong schema này.
            for (int i = 0; i < 100 && waitingBehind(pid) < requests.size(); i++) {
                Thread.sleep(100);
            }
            assertEquals(requests.size(), waitingBehind(pid), "Request phải đang chờ khóa");
            if (meanwhile != null) {
                statement.execute(meanwhile);
            }
            holder.commit();
            List<ResultActions> results = new ArrayList<>();
            for (Future<ResultActions> request : running) {
                results.add(request.get());
            }
            return results;
        } finally {
            threads.shutdownNow();
        }
    }

    private static int waitingBehind(int pid) {
        return root.queryForObject("""
                WITH RECURSIVE waiting(pid) AS (
                    SELECT ?::int UNION
                    SELECT a.pid FROM pg_stat_activity a, waiting w
                    WHERE a.wait_event_type = 'Lock' AND w.pid = ANY (pg_blocking_pids(a.pid)))
                SELECT count(*) - 1 FROM waiting""", Integer.class, pid);
    }

    private static List<ResultActions> together(List<Callable<ResultActions>> requests) throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(requests.size());
        try {
            List<ResultActions> results = new ArrayList<>();
            for (Future<ResultActions> request : threads.invokeAll(requests)) {
                results.add(request.get());
            }
            return results;
        } finally {
            threads.shutdownNow();
        }
    }

    private ResultActions orderForm(String name, String phone, String token) throws Exception {
        return post("/api/v1/enrollments", Map.of("fullName", name, "phone", phone), token);
    }

    private JsonNode order(String name, String phone, String token) throws Exception {
        return json(orderForm(name, phone, token).andExpect(status().isCreated()));
    }

    private ResultActions confirm(String order, String admin) throws Exception {
        return send(MockMvcRequest.post("/api/v1/admin/enrollments/" + order + "/confirm"), admin);
    }

    private ResultActions pay(long id, String note) throws Exception {
        return mvc.perform(MockMvcRequest.post("/api/v1/payments/sepay").contentType("application/json")
                .header("Authorization", "Apikey bank-secret").content(mapper.writeValueAsString(
                        Map.of("id", id, "content", note, "transferType", "in", "transferAmount", 699_000))));
    }

    private ResultActions activate(String link) throws Exception {
        return post("/api/v1/auth/links/use",
                Map.of("token", link, "username", "hv" + UUID.randomUUID().toString().substring(0, 8), "password", "hoc-ice-2027"), null);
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
        // Mỗi request một địa chỉ, để số bài kiểm thử không bị giới hạn số lượt theo địa chỉ.
        request.header("X-Forwarded-For", UUID.randomUUID().toString());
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
