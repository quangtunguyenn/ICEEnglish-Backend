package com.ice.iceenglish.modules.account;

import com.ice.iceenglish.core.mail.Mail;
import com.ice.iceenglish.core.mail.Mailer;
import com.ice.iceenglish.core.security.UserRoleCache;
import com.ice.iceenglish.core.text.SearchText;
import com.ice.iceenglish.modules.account.AccountDtos.AccountRow;
import com.ice.iceenglish.modules.account.AccountDtos.InviteRequest;
import com.ice.iceenglish.modules.account.AccountDtos.IssuedLink;
import com.ice.iceenglish.modules.account.AccountLink.Purpose;
import com.ice.iceenglish.modules.study.StudyService;
import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import com.ice.iceenglish.modules.users.service.StudentManagementService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Việc của quản trị viên: mời người vào học, cấp lại đường dẫn, chuyển tài khoản miễn phí thành học viên. */
@Service
@RequiredArgsConstructor
public class AccountAdminService {

    private static final Set<String> INVITABLE = Set.of("STUDENT", "TEACHER");
    private static final Set<String> LEARNERS = Set.of("STUDENT", "MEMBER");

    /** Khóa chung cho việc cấp số báo danh, để hai học viên nhận học phí cùng lúc không trùng số. */
    private static final long CANDIDATE_NUMBER_LOCK = 20_270_625L;
    /** Bỏ dấu và viết thường ngay trong database, khớp với {@link SearchText#normalize}. */
    private static final String SEARCHABLE = "replace(lower(regexp_replace(normalize("
            + "replace(concat_ws(' ', full_name, email, phone, username), 'Đ', 'đ'), NFD), '[\\u0300-\\u036f]', '', 'g')), 'đ', 'd')";
    private static final String LIST_SQL = """
            SELECT u.id, u.role, u.full_name, u.username, u.email, u.email_verified, u.phone, u.is_active,
                   u.password_hash IS NOT NULL OR u.google_sub IS NOT NULL AS activated,
                   u.created_at, u.last_seen_at, h.exam_count, h.best_score, h.last_score,
                   CASE WHEN jsonb_typeof(p.data #> '{goal,target}') = 'number'
                        THEN (p.data #>> '{goal,target}')::numeric END AS target_score,
                   (SELECT count(*) FROM jsonb_each(%s) item
                    WHERE item.value -> 'del' IS NULL) AS saved_words
            FROM (SELECT * FROM users WHERE role = ? AND strpos(%s, ?) > 0
                  ORDER BY COALESCE(last_seen_at, created_at) DESC LIMIT 1000) u
            LEFT JOIN study_docs p ON p.user_id = u.id AND p.kind = 'progress'
            LEFT JOIN study_docs w ON w.user_id = u.id AND w.kind = 'words'
            LEFT JOIN LATERAL (
                SELECT count(*) AS exam_count, max(score) AS best_score,
                       (array_agg(score ORDER BY at DESC NULLS LAST) FILTER (WHERE score IS NOT NULL))[1] AS last_score
                FROM (SELECT CASE WHEN jsonb_typeof(e.value -> 'score') = 'number' THEN (e.value ->> 'score')::numeric END AS score,
                             CASE WHEN jsonb_typeof(e.value -> 'at') = 'number' THEN (e.value ->> 'at')::numeric END AS at
                      FROM jsonb_each(%s) e) attempt
            ) h ON true
            ORDER BY COALESCE(u.last_seen_at, u.created_at) DESC""".formatted(
            StudyService.jsonObject("w.data -> 'items'"), SEARCHABLE, StudyService.jsonObject("p.data -> 'history'"));

    private final UserRepository users;
    private final StudentManagementService students;
    private final UserRoleCache roles;
    private final AccountLinks links;
    private final AccountService accounts;
    private final Mailer mailer;
    private final JdbcTemplate jdbc;
    private final Clock serverClock;

    @Transactional(readOnly = true)
    public List<AccountRow> list(String role, String keyword) {
        return jdbc.query(LIST_SQL,
                (row, index) -> new AccountRow(row.getObject("id", UUID.class), row.getString("role"),
                        row.getString("full_name"), row.getString("username"), row.getString("email"),
                        row.getBoolean("email_verified"), row.getString("phone"), row.getBoolean("is_active"),
                        row.getBoolean("activated"), time(row.getTimestamp("created_at")),
                        time(row.getTimestamp("last_seen_at")), row.getInt("exam_count"),
                        number(row.getBigDecimal("best_score")), number(row.getBigDecimal("last_score")),
                        number(row.getBigDecimal("target_score")), row.getInt("saved_words")),
                normalizeRole(role), SearchText.normalize(keyword));
    }

    /** Tạo học viên hoặc giáo viên chưa có mật khẩu, trả về đường dẫn để gửi cho họ tự đặt. */
    @Transactional
    public IssuedLink invite(InviteRequest input) {
        String role = input.role() == null ? "STUDENT" : normalizeRole(input.role());
        if (!INVITABLE.contains(role)) {
            throw AccountRules.badRequest("Chỉ mời được học viên hoặc giáo viên.");
        }
        String email = AccountRules.emailOrNull(input.email());
        if (email != null && users.existsByEmail(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Email này đã có tài khoản. Tìm trong danh sách rồi chuyển tài khoản đó thành học viên.");
        }
        String phone = input.phone() == null || input.phone().isBlank() ? null : AccountRules.phone(input.phone());
        User user = users.save(newAccount(role, AccountRules.fullName(input.fullName()), phone, email));
        return issueActivation(user);
    }

    /** Dùng khi quên mật khẩu hoặc làm mất đường dẫn kích hoạt. Không cấp cho tài khoản quản trị. */
    @Transactional
    public IssuedLink reissue(UUID id) {
        User user = require(id);
        if ("ADMIN".equals(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Không cấp đường dẫn cho tài khoản quản trị ở đây.");
        }
        if (user.getPasswordHash() == null && user.getGoogleSub() == null) {
            return issueActivation(user);
        }
        Duration valid = Duration.ofDays(2);
        String token = links.issue(Purpose.RESET, user.getId(), null, valid);
        return new IssuedLink(user.getId(), Purpose.RESET.name(), token, LocalDateTime.now(serverClock).plus(valid));
    }

    @Transactional
    public void changeRole(UUID id, String role) {
        String target = normalizeRole(role);
        User user = require(id);
        if (!LEARNERS.contains(target) || !LEARNERS.contains(user.getRole())) {
            throw AccountRules.badRequest("Chỉ chuyển qua lại giữa tài khoản miễn phí và học viên.");
        }
        if ("STUDENT".equals(target)) {
            makeStudent(user);
            askToVerifyEmail(user);
        } else {
            user.setRole(target);
            roles.evictAfterCommit(user.getUsername());
        }
    }

    @Transactional
    public void deleteMember(UUID id) {
        User user = require(id);
        if (!"MEMBER".equals(user.getRole())) {
            throw AccountRules.badRequest("Ở đây chỉ xóa được tài khoản miễn phí.");
        }
        students.deleteWithWork(user);
    }

    /** Học viên chỉ lấy lại được mật khẩu qua email đã xác nhận, nên nhắc xác nhận ngay khi lên học viên. */
    public void askToVerifyEmail(User user) {
        accounts.askToVerifyEmail(user);
    }

    public boolean isLearner(User user) {
        return LEARNERS.contains(user.getRole());
    }

    /**
     * Học viên mới có ngay số báo danh và mật khẩu phòng thi để thi thử, không phải chờ nhập tay. Gọi trong transaction.
     */
    public void makeStudent(User user) {
        if (!isLearner(user)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đây là tài khoản giáo viên hoặc quản trị, không chuyển thành học viên.");
        }
        user.setRole("STUDENT");
        roles.evictAfterCommit(user.getUsername());
        if (user.getStudentIrn() == null || user.getStudentIrn().isBlank()) {
            user.setStudentIrn(nextCandidateNumber());
        }
        if (user.getPasswordMock() == null || user.getPasswordMock().isBlank()) {
            user.setPasswordMock(String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000)));
        }
    }

    public User newAccount(String role, String fullName, String phone, String email) {
        User user = User.builder().username(accounts.freeUsername()).role(role).fullName(fullName).phone(phone).email(email).build();
        if ("STUDENT".equals(role)) {
            makeStudent(user);
        }
        return user;
    }

    /** Đường dẫn hiện trên trang hoặc để quản trị viên chuyển tay: mở nó không chứng minh được ai là chủ email. */
    public IssuedLink activationLink(User user) {
        String token = links.issue(Purpose.ACTIVATE, user.getId(), null, AccountService.INVITE_VALID);
        return new IssuedLink(user.getId(), Purpose.ACTIVATE.name(), token,
                LocalDateTime.now(serverClock).plus(AccountService.INVITE_VALID));
    }

    /** Gửi thư kích hoạt với một đường dẫn riêng, rồi trả về đường dẫn khác cho quản trị viên. */
    public IssuedLink issueActivation(User user) {
        return issueActivation(user, user.getEmail());
    }

    /** `sendTo` khác email của tài khoản khi email đó đã thuộc về một tài khoản khác. */
    public IssuedLink issueActivation(User user, String sendTo) {
        if (sendTo != null && mailer.isEnabled()) {
            String token = links.issue(Purpose.ACTIVATE, user.getId(), user.getEmail(), AccountService.INVITE_VALID);
            boolean teacher = "TEACHER".equals(user.getRole());
            boolean separate = !sendTo.equals(user.getEmail());
            mailer.send(sendTo, Mail.about(teacher ? "Tài khoản giảng viên ICE English" : "Tài khoản học viên ICE English")
                    .title("Chào " + user.getFullName() + "!")
                    .paragraph(teacher
                            ? "ICE đã mở tài khoản giảng viên cho bạn. Bấm nút dưới đây để chọn tên đăng nhập và mật khẩu."
                            : "Bạn đã là học viên ICE Masterclass. Bấm nút dưới đây để chọn tên đăng nhập và mật khẩu, "
                                    + "rồi mở toàn bộ đề, từ vựng và bài đọc."
                                    + (separate ? " Email này đã có một tài khoản miễn phí từ trước, nên bạn đăng nhập vào lớp "
                                            + "bằng tên đăng nhập sắp chọn, không phải bằng email." : ""))
                    .button("Kích hoạt tài khoản", accounts.linkUrl(token))
                    .small("Đường dẫn dùng được một lần, trong 30 ngày.").build(), Mailer.Priority.ESSENTIAL);
        }
        return activationLink(user);
    }

    /** Ví dụ ICE2027001, tính theo năm thi của khóa đang học. */
    private String nextCandidateNumber() {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", row -> { }, CANDIDATE_NUMBER_LOCK);
        LocalDate today = LocalDate.now(serverClock);
        String prefix = "ICE" + (today.getMonthValue() > 6 ? today.getYear() + 1 : today.getYear());
        long number = users.countByStudentIrnStartingWith(prefix) + 1;
        String candidate = prefix + String.format("%03d", number);
        while (users.existsByStudentIrn(candidate)) {
            candidate = prefix + String.format("%03d", ++number);
        }
        return candidate;
    }

    private User require(UUID id) {
        return users.findByIdForUpdate(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tài khoản."));
    }

    private static String normalizeRole(String role) {
        return role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
    }

    private static LocalDateTime time(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    /** Điểm ngoài thang 10 là dữ liệu hỏng, bỏ qua. */
    private static Double number(BigDecimal value) {
        return value == null || value.signum() < 0 || value.compareTo(BigDecimal.TEN) > 0 ? null : value.doubleValue();
    }
}
