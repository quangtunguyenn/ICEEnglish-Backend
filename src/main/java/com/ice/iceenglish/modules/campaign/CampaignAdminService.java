package com.ice.iceenglish.modules.campaign;

import com.ice.iceenglish.modules.account.AccountRules;
import com.ice.iceenglish.modules.campaign.CampaignDtos.*;
import com.ice.iceenglish.modules.exams.repository.ExamRepository;
import com.ice.iceenglish.modules.site.SiteSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Cài đặt từng tập và các con số ICE cần cho buổi chữa chung, video tập sau và buổi họp số liệu. */
@Service
@RequiredArgsConstructor
public class CampaignAdminService {

    private static final int MAX_WEEK = 60;
    private static final int MAX_OPEN_DAYS = 60;
    private static final int MAX_QUESTIONS = 40;
    private static final int MAX_CONTENT = 300_000;

    private final CampaignRoundRepository rounds;
    private final CampaignService campaign;
    private final ExamRepository exams;
    private final JdbcTemplate jdbc;
    private final CampaignSeatService seats;

    @Transactional(readOnly = true)
    public List<AdminRound> list() {
        return rounds.findAllByOrderByWeekDesc().stream().map(CampaignAdminService::toAdmin).toList();
    }

    @Transactional
    public AdminRound save(int week, RoundRequest input) {
        CampaignRound round = rounds.findById(week).orElseGet(() -> newRound(week));
        apply(round, input);
        CampaignRound saved = rounds.saveAndFlush(round);
        seats.followSchedule();
        campaign.evictView();
        return toAdmin(saved);
    }

    /** Nạp lịch từ tệp: thêm tập mới, điền tập còn trống, không đụng vào tập đã duyệt đăng. */
    @Transactional
    public ImportResult importRounds(List<RoundRequest> input) {
        if (input == null || input.isEmpty() || input.size() > MAX_WEEK
                || input.stream().anyMatch(item -> item == null || item.week() == null)) {
            throw AccountRules.badRequest("Tệp lịch chưa đúng định dạng.");
        }
        int added = 0;
        int updated = 0;
        int skipped = 0;
        for (RoundRequest item : input) {
            CampaignRound known = rounds.findById(item.week()).orElse(null);
            if (known != null && known.isPublished()) {
                skipped++;
                continue;
            }
            CampaignRound round = known == null ? newRound(item.week()) : known;
            try {
                apply(round, item);
            } catch (ResponseStatusException wrong) {
                throw AccountRules.badRequest("Tập " + item.week() + ": " + wrong.getReason());
            }
            round.setPublished(false);
            rounds.save(round);
            if (known == null) {
                added++;
            } else {
                updated++;
            }
        }
        campaign.evictView();
        return new ImportResult(added, updated, skipped);
    }

    @Transactional
    public void delete(int week) {
        Long entries = jdbc.queryForObject("SELECT count(*) FROM campaign_entries WHERE week = ?", Long.class, week);
        if (entries != null && entries > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Tập này đã có " + entries + " bạn làm bài nên không xóa được. Bạn có thể bỏ duyệt để ẩn đi.");
        }
        rounds.deleteById(week);
        campaign.evictView();
    }

    private static CampaignRound newRound(int week) {
        if (week < 0 || week > MAX_WEEK) {
            throw AccountRules.badRequest("Số tập từ 0 đến " + MAX_WEEK + ".");
        }
        CampaignRound round = new CampaignRound();
        round.setWeek(week);
        return round;
    }

    private void apply(CampaignRound round, RoundRequest input) {
        if (input.opensOn() == null) {
            throw AccountRules.badRequest("Chọn ngày mở bài.");
        }
        round.setOpensOn(input.opensOn());
        LocalDateTime closesAt = input.closesAt() == null ? CampaignRound.defaultClosing(input.opensOn()) : input.closesAt();
        if (!closesAt.isAfter(input.opensOn().atStartOfDay()) || closesAt.isAfter(input.opensOn().plusDays(MAX_OPEN_DAYS).atStartOfDay())) {
            throw AccountRules.badRequest("Giờ khóa sổ phải sau ngày mở bài và không quá " + MAX_OPEN_DAYS + " ngày.");
        }
        round.setClosesAt(closesAt);
        round.setTitle(required(input.title(), 160, "Tên tập"));
        round.setTopic(text(input.topic(), 120, "Kiến thức đi kèm"));
        round.setSource(text(input.source(), 160, "Tên đề và nguồn"));
        Content content = content(input);
        boolean started = round.getContent() != null && hasEntries(round.getWeek());
        if (started && content.questions().size() != round.getQuestionCount()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Đã có bạn làm bài nên không đổi số câu được nữa. Bạn vẫn sửa được chữ trong từng câu.");
        }
        round.writeContent(content);
        if (round.getContent().length() > MAX_CONTENT) {
            throw AccountRules.badRequest("Bài của tập dài quá. Bạn rút bớt bài đọc nhé.");
        }
        int minutes = input.minutes() == null ? Math.max(1, content.questions().size()) : input.minutes();
        if (minutes < 1 || minutes > 120) {
            throw AccountRules.badRequest("Số phút từ 1 đến 120.");
        }
        round.setMinutes(minutes);
        round.setInviteLine(text(input.inviteLine(), 240, "Dòng lời mời"));
        round.setMainButton(button(input.mainButton()));
        // Buổi chữa chung chỉ có khi ICE đặt giờ, để không hứa một buổi chưa chắc diễn ra.
        round.setSessionAt(Boolean.TRUE.equals(input.noSession()) ? null : input.sessionAt());
        round.setSessionUrl(sessionUrl(input.sessionUrl()));
        if (input.examId() != null && !exams.existsById(input.examId())) {
            throw AccountRules.badRequest("Không tìm thấy đề thi trọn vừa chọn.");
        }
        round.setExamId(input.examId());
        round.setVideoUrl(SiteSettingsService.videoUrl(input.videoUrl()));
        round.setPublished(Boolean.TRUE.equals(input.published()));
        round.setWinner(text(input.winner(), 80, "Trường được vinh danh"));
        round.setUpdatedAt(campaign.now());
        if (started) {
            regrade(round, content);
        }
    }

    /** Sửa đáp án sau khi đã có bạn làm thì tính lại số câu đúng, để thống kê không lệch với lời giải. */
    private void regrade(CampaignRound round, Content content) {
        List<Object[]> changes = new ArrayList<>();
        jdbc.query("SELECT participant, answers FROM campaign_entries WHERE week = ?", row -> {
            String answers = row.getString("answers");
            int correct = 0;
            for (int i = 0; i < answers.length(); i++) {
                if (content.questions().get(i).answer().charAt(0) == answers.charAt(i)) {
                    correct++;
                }
            }
            changes.add(new Object[] { correct, round.getWeek(), row.getString("participant"), correct });
        }, round.getWeek());
        jdbc.batchUpdate("UPDATE campaign_entries SET correct = ? WHERE week = ? AND participant = ? AND correct <> ?", changes);
    }

    private boolean hasEntries(int week) {
        return !jdbc.queryForList("SELECT 1 FROM campaign_entries WHERE week = ? LIMIT 1", Integer.class, week).isEmpty();
    }

    private static Content content(RoundRequest input) {
        List<Question> raw = input.questions() == null ? List.of() : input.questions();
        if (raw.size() > MAX_QUESTIONS) {
            throw AccountRules.badRequest("Bài của tập có tối đa " + MAX_QUESTIONS + " câu.");
        }
        Map<String, String> given = input.passages() == null ? Map.of() : input.passages();
        Map<String, String> passages = new LinkedHashMap<>();
        List<Question> questions = new ArrayList<>();
        for (Question item : raw) {
            String label = "Câu " + (questions.size() + 1) + ": ";
            List<String> options = item.options() == null ? List.of() : item.options();
            if (options.size() != 4) {
                throw AccountRules.badRequest(label + "cần đủ bốn lựa chọn.");
            }
            List<String> cleaned = options.stream().map(option -> required(option, 1000, label + "lựa chọn")).toList();
            if (cleaned.stream().map(option -> option.toLowerCase(Locale.ROOT)).distinct().count() < 4) {
                throw AccountRules.badRequest(label + "bốn lựa chọn phải khác nhau.");
            }
            String answer = item.answer() == null ? "" : item.answer().trim().toUpperCase(Locale.ROOT);
            if (!answer.matches("[ABCD]")) {
                throw AccountRules.badRequest(label + "chọn đáp án A, B, C hoặc D.");
            }
            String key = item.passage() == null || item.passage().isBlank() ? null : item.passage().trim();
            if (key != null) {
                passages.put(key, required(given.get(key), 12_000, label + "bài đọc"));
            }
            questions.add(new Question(text(item.type(), 40, label + "dạng bài"), required(item.text(), 5000, label + "đề bài"),
                    cleaned, answer, required(item.explanation(), 5000, label + "lời giải"), key));
        }
        return new Content(questions, passages);
    }

    private static String button(String raw) {
        try {
            return CampaignRound.Button.valueOf(raw == null || raw.isBlank() ? "EXAM" : raw.trim()).name();
        } catch (IllegalArgumentException unknown) {
            throw AccountRules.badRequest("Chọn nút nổi bật trong danh sách nhé.");
        }
    }

    private static String sessionUrl(String raw) {
        String url = text(raw, 500, "Đường vào buổi chữa");
        if (url != null && !url.matches("https://[^\\s<>\"]+")) {
            throw AccountRules.badRequest("Đường vào buổi chữa phải bắt đầu bằng https://.");
        }
        return url;
    }

    private static AdminRound toAdmin(CampaignRound r) {
        Content content = r.readContent();
        return new AdminRound(r.getWeek(), r.getOpensOn(), r.getClosesAt(), r.getTitle(), r.getTopic(), r.getSource(),
                r.getMinutes(), content.questions(), content.passages(), r.getInviteLine(), r.getMainButton(),
                r.getSessionAt(), r.getSessionUrl(), r.getExamId(), r.getVideoUrl(), r.isPublished(), r.getWinner());
    }

    /* ── Con số ── */

    @Transactional(readOnly = true)
    public RoundStats stats(int week) {
        CampaignRound round = rounds.findById(week)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chưa có tập này."));
        Map<String, Long> takesExam = new LinkedHashMap<>();
        jdbc.query("SELECT takes_exam, count(*) AS total FROM campaign_entries WHERE week = ? AND takes_exam IS NOT NULL "
                + "GROUP BY takes_exam", row -> { takesExam.put(row.getString(1), row.getLong(2)); }, week);
        List<TeacherQuestion> asked = jdbc.query("""
                SELECT school, teacher_question, created_at FROM campaign_entries WHERE week = ? AND teacher_question IS NOT NULL
                ORDER BY created_at DESC LIMIT 100""", (row, index) -> new TeacherQuestion(row.getString("school"),
                row.getString("teacher_question"), row.getTimestamp("created_at").toLocalDateTime()), week);
        CampaignService.Standing standing = campaign.standing(round);
        return new RoundStats(week, standing.counts(), campaign.otherSchoolStats(round), standing.resting(), standing.winner(),
                takesExam, questionStats(round), asked, examStats(week));
    }

    private List<QuestionStats> questionStats(CampaignRound round) {
        List<Question> questions = round.readContent().questions();
        int[][] picks = new int[questions.size()][5];
        jdbc.query("SELECT answers FROM campaign_entries WHERE week = ?", row -> {
            String answers = row.getString(1);
            for (int i = 0; i < Math.min(picks.length, answers.length()); i++) {
                int at = "ABCD-".indexOf(answers.charAt(i));
                picks[i][at < 0 ? 4 : at]++;
            }
        }, round.getWeek());
        List<QuestionStats> stats = new ArrayList<>();
        for (int i = 0; i < picks.length; i++) {
            stats.add(toStats(i + 1, questions.get(i).answer(), picks[i]));
        }
        return stats;
    }

    /** Bài thi trọn đề của các bạn giữ chỗ, để thầy biết nên chữa câu nào trước. */
    private List<QuestionStats> examStats(int week) {
        return jdbc.query("""
                SELECT q.id, q.correct_opt, p.order_index AS part, q.order_index AS number,
                       count(*) FILTER (WHERE a.answers ->> q.id::text = 'A') AS pick_a,
                       count(*) FILTER (WHERE a.answers ->> q.id::text = 'B') AS pick_b,
                       count(*) FILTER (WHERE a.answers ->> q.id::text = 'C') AS pick_c,
                       count(*) FILTER (WHERE a.answers ->> q.id::text = 'D') AS pick_d,
                       count(*) AS total
                FROM campaign_seats s
                JOIN guest_attempts a ON a.id = s.attempt_id AND a.submitted_at IS NOT NULL AND a.answers IS NOT NULL
                JOIN exam_parts p ON p.exam_id = a.exam_id JOIN questions q ON q.part_id = p.id
                WHERE s.week = ? GROUP BY q.id, q.correct_opt, p.order_index, q.order_index
                ORDER BY p.order_index, q.order_index""", (row, index) -> {
                    int[] picks = { row.getInt("pick_a"), row.getInt("pick_b"), row.getInt("pick_c"), row.getInt("pick_d"), 0 };
                    picks[4] = row.getInt("total") - picks[0] - picks[1] - picks[2] - picks[3];
                    return toStats(index + 1, row.getString("correct_opt"), picks);
                }, week);
    }

    private static QuestionStats toStats(int number, String answer, int[] picks) {
        int total = Arrays.stream(picks, 0, 4).sum();
        int right = picks["ABCD".indexOf(answer.trim())];
        return new QuestionStats(number, answer.trim(), Arrays.stream(picks).boxed().toList(), total - right, total);
    }

    /** Mỗi tập tính từ ngày mở tới trước ngày mở của tập sau. Học viên là đơn ghi danh đã nhận tiền trong thời gian đó. */
    @Transactional(readOnly = true)
    public List<ReportRow> report() {
        return jdbc.query("""
                WITH weeks AS (
                    SELECT r.*, COALESCE(lead(opens_on) OVER (ORDER BY opens_on), opens_on + 7) AS ends_on
                    FROM campaign_rounds r)
                SELECT w.week, w.opens_on, w.title, w.video_views, w.fix_note,
                    (SELECT COALESCE(sum(total), 0) FROM daily_events e WHERE e.name = 'visit' AND e.day >= w.opens_on AND e.day < w.ends_on) AS visits,
                    (SELECT COALESCE(sum(total), 0) FROM daily_events e WHERE e.name = 'week_started' AND e.day >= w.opens_on AND e.day < w.ends_on) AS started,
                    (SELECT count(*) FROM campaign_entries e WHERE e.week = w.week) AS scored,
                    (SELECT count(DISTINCT s.phone) FROM campaign_seats s WHERE s.week = w.week) AS seats,
                    (SELECT count(DISTINCT s.phone) FROM campaign_seats s WHERE s.week = w.week AND s.attended) AS attended,
                    (SELECT count(*) FROM enrollments n WHERE n.status = 'PAID' AND n.created_at >= w.opens_on AND n.created_at < w.ends_on) AS students
                FROM weeks w WHERE w.published AND w.opens_on <= ? ORDER BY w.opens_on DESC""",
                (row, index) -> new ReportRow(row.getInt("week"), row.getDate("opens_on").toLocalDate(), row.getString("title"),
                        (Integer) row.getObject("video_views"), row.getLong("visits"), row.getLong("started"),
                        row.getLong("scored"), row.getLong("seats"), row.getLong("attended"),
                        row.getLong("students"), row.getString("fix_note")),
                java.sql.Date.valueOf(campaign.now().toLocalDate()));
    }

    @Transactional
    public void note(int week, ReportNote input) {
        if (input.views() != null && input.views() < 0) {
            throw AccountRules.badRequest("Lượt xem là số từ 0 trở lên.");
        }
        jdbc.update("UPDATE campaign_rounds SET video_views = ?, fix_note = ? WHERE week = ?",
                input.views(), text(input.note(), 300, "Ghi chú"), week);
    }

    private static String required(String value, int max, String label) {
        String text = text(value, max, label);
        if (text == null) {
            throw AccountRules.badRequest(label + " đang trống.");
        }
        return text;
    }

    private static String text(String value, int max, String label) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        if (text.length() > max) {
            throw AccountRules.badRequest(label + " dài quá, tối đa " + max + " ký tự.");
        }
        return text;
    }
}
