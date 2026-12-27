package com.ice.iceenglish.modules.study;

import com.ice.iceenglish.modules.account.AccountRules;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StudyService {

    /** {@code data} có giá trị khi bản trên máy chủ mới hơn, để trình duyệt gộp rồi gửi lại. */
    public record Saved(int version, String data) {
        boolean conflict() {
            return data != null;
        }
    }

    static final Set<String> KINDS = Set.of("words", "mistakes", "progress");
    /** Khoảng 1.500 từ hoặc 150 câu sai; trình duyệt tự cắt bớt phần cũ trước khi tới mức này. */
    static final int MAX_CHARS = 400_000;

    private final JdbcTemplate jdbc;
    private final Clock serverClock;

    /**
     * Biểu thức SQL trả về đúng object JSON đó, hoặc object rỗng khi nó thiếu hay mang kiểu khác. Trình duyệt gửi gì thì
     * máy chủ cất nấy, nên mọi câu lệnh đọc sâu bên trong đều phải đi qua đây.
     */
    public static String jsonObject(String expression) {
        return "(CASE WHEN jsonb_typeof(" + expression + ") = 'object' THEN " + expression + " ELSE '{}' END)";
    }

    /** Ghép thẳng chuỗi JSON từ database, không cần dựng lại đối tượng trong bộ nhớ. */
    @Transactional(readOnly = true)
    public String all(String username) {
        List<String> docs = jdbc.query("""
                SELECT d.kind, d.version, d.data::text AS body FROM study_docs d
                JOIN users u ON u.id = d.user_id WHERE u.username = ?""",
                (row, index) -> "\"" + row.getString("kind") + "\":{\"version\":" + row.getInt("version")
                        + ",\"data\":" + row.getString("body") + "}", username);
        return docs.stream().collect(Collectors.joining(",", "{", "}"));
    }

    @Transactional
    public Saved save(String username, String kind, int baseVersion, String json) {
        requireKind(kind);
        String body = json == null ? "" : json.strip();
        if (!body.startsWith("{") || body.length() > MAX_CHARS) {
            throw AccountRules.badRequest("Dữ liệu tự học không hợp lệ hoặc quá lớn.");
        }
        Timestamp now = Timestamp.valueOf(LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS));
        List<Integer> saved;
        try {
            // Cùng một phiên bản gốc thì chỉ một máy ghi được, máy còn lại nhận bản mới để gộp.
            saved = baseVersion <= 0
                    ? jdbc.queryForList("""
                            INSERT INTO study_docs (user_id, kind, version, data, updated_at)
                            SELECT id, ?, 1, ?::jsonb, ? FROM users WHERE username = ?
                            ON CONFLICT (user_id, kind) DO NOTHING RETURNING version""",
                            Integer.class, kind, body, now, username)
                    : jdbc.queryForList("""
                            UPDATE study_docs SET data = ?::jsonb, version = version + 1, updated_at = ?
                            WHERE user_id = (SELECT id FROM users WHERE username = ?) AND kind = ? AND version = ?
                            RETURNING version""",
                            Integer.class, body, now, username, kind, baseVersion);
        } catch (DataAccessException invalidJson) {
            throw AccountRules.badRequest("Dữ liệu tự học không đúng định dạng.");
        }
        if (!saved.isEmpty()) {
            return new Saved(saved.get(0), null);
        }
        return jdbc.query("""
                SELECT d.version, d.data::text AS body FROM study_docs d
                JOIN users u ON u.id = d.user_id WHERE u.username = ? AND d.kind = ?""",
                (row, index) -> new Saved(row.getInt("version"), row.getString("body")), username, kind)
                .stream().findFirst()
                // Máy này nhớ một phiên bản mà máy chủ không còn: cho gửi lại từ đầu.
                .orElse(new Saved(0, "{}"));
    }

    /** Mở (hoặc xem lại) đường dẫn báo cáo gửi ba mẹ. */
    @Transactional
    public UUID openReport(String username) {
        jdbc.update("UPDATE users SET report_token = COALESCE(report_token, ?) WHERE username = ?", UUID.randomUUID(), username);
        return jdbc.queryForObject("SELECT report_token FROM users WHERE username = ?", UUID.class, username);
    }

    @Transactional
    public void closeReport(String username) {
        jdbc.update("UPDATE users SET report_token = NULL WHERE username = ?", username);
    }

    /**
     * Phần được phép cho ba mẹ xem: tên gọi, điểm, ngày học, mục tiêu và số từ. Không có email, số điện thoại
     * hay nội dung câu sai.
     */
    @Transactional(readOnly = true)
    public String report(UUID token) {
        return jdbc.queryForList("""
                SELECT jsonb_build_object(
                    'name', regexp_replace(trim(COALESCE(u.full_name, '')), '^.*\\s', ''),
                    'student', u.role = 'STUDENT',
                    'updatedAt', to_char(p.updated_at, 'YYYY-MM-DD"T"HH24:MI:SS'),
                    'history', %s,
                    'days', %s,
                    'goal', p.data -> 'goal',
                    'words', (SELECT count(*) FROM jsonb_each(%s) item
                              WHERE item.value -> 'del' IS NULL)
                )::text
                FROM users u
                LEFT JOIN study_docs p ON p.user_id = u.id AND p.kind = 'progress'
                LEFT JOIN study_docs w ON w.user_id = u.id AND w.kind = 'words'
                WHERE u.report_token = ? AND u.is_active""".formatted(
                        jsonObject("p.data -> 'history'"), jsonObject("p.data -> 'days'"), jsonObject("w.data -> 'items'")),
                String.class, token).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Báo cáo này đã đóng hoặc đường dẫn chưa đúng."));
    }

    private static void requireKind(String kind) {
        if (!KINDS.contains(kind)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không có loại dữ liệu này.");
        }
    }
}
