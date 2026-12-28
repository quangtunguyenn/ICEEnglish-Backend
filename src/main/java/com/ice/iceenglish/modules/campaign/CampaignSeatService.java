package com.ice.iceenglish.modules.campaign;

import com.ice.iceenglish.modules.account.AccountRules;
import com.ice.iceenglish.modules.campaign.CampaignDtos.AdminSeat;
import com.ice.iceenglish.modules.campaign.CampaignDtos.SeatRequest;
import com.ice.iceenglish.modules.campaign.CampaignDtos.SeatView;
import com.ice.iceenglish.modules.consultation.LeadNotifier;
import com.ice.iceenglish.modules.exams.entity.Exam;
import com.ice.iceenglish.modules.exams.repository.ExamRepository;
import com.ice.iceenglish.modules.site.EventCounter;
import lombok.RequiredArgsConstructor;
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
import java.util.UUID;

/**
 * Giữ chỗ thi trọn đề và dự buổi chữa. Mã vé là chìa khóa mở đề của tập, nên học sinh không cần tạo tài khoản và
 * không bị chặn đúng lúc muốn thi.
 */
@Service
@RequiredArgsConstructor
public class CampaignSeatService {

    private final CampaignService campaign;
    private final CampaignRoundRepository rounds;
    private final ExamRepository exams;
    private final JdbcTemplate jdbc;
    private final LeadNotifier notifier;
    private final EventCounter events;
    private final Clock serverClock;

    /** Luôn cấp vé mới. Không bao giờ trả lại vé cũ theo số điện thoại, vì người lạ có thể biết số của bạn khác. */
    @Transactional
    public SeatView reserve(SeatRequest input) {
        if (!Boolean.TRUE.equals(input.consent())) {
            throw AccountRules.badRequest("Bạn đánh dấu vào ô đồng ý để ICE được nhắn lịch thi và kết quả nhé.");
        }
        String name = AccountRules.fullName(input.name());
        if (name.length() > 60) {
            throw AccountRules.badRequest("Tên dài quá, bạn ghi tên thường gọi nhé.");
        }
        String phone = AccountRules.phone(input.phone());
        LocalDateTime now = now();
        // Vé đi theo buổi chữa sắp tới, không theo bài đang mở: khóa sổ rồi mà giữ chỗ là cho tập sau.
        CampaignRound round = CampaignService.roundOfNextSession(rounds.findAllByOrderByWeekDesc(), now).orElse(null);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO campaign_seats (id, week, name, phone, school, source, score_note, session_at, attended,
                    consent_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, false, ?, ?)""",
                id, round == null ? 0 : round.getWeek(), name, phone, CampaignService.schoolName(input.school()),
                AccountRules.note(input.source(), 40), AccountRules.note(input.scoreNote(), 120),
                timestamp(round == null ? null : round.getSessionAt()),
                Timestamp.valueOf(now), Timestamp.valueOf(now));
        events.count("seat_reserved");
        notifier.message("Có bạn mới giữ chỗ buổi chữa đề.\nMở mục Chiến dịch để nhắn Zalo xác nhận.");
        return view(id);
    }

    /**
     * Gọi sau khi quản trị viên đổi lịch: vé cũ theo giờ mới, vé giữ trước khi có lịch thì vào buổi gần nhất.
     * Buổi đã diễn ra thì giữ nguyên.
     */
    @Transactional
    public void followSchedule() {
        Timestamp now = Timestamp.valueOf(now());
        jdbc.update("""
                UPDATE campaign_seats s SET session_at = r.session_at FROM campaign_rounds r
                WHERE r.week = s.week AND r.published AND s.session_at IS DISTINCT FROM r.session_at
                    AND (s.session_at > ? OR (s.session_at IS NULL AND r.session_at > ?))""", now, now);
        jdbc.update("""
                UPDATE campaign_seats s SET week = r.week, session_at = r.session_at FROM (
                    SELECT week, session_at FROM campaign_rounds WHERE published AND session_at > ?
                    ORDER BY session_at, exam_id IS NULL, opens_on LIMIT 1) r
                WHERE s.week = 0 AND s.session_at IS NULL""", now);
    }

    private record Seat(UUID id, int week, String name, LocalDateTime sessionAt, UUID attemptId) {
    }

    @Transactional(readOnly = true)
    public SeatView view(UUID id) {
        Seat seat = find(id);
        CampaignRound round = rounds.findById(seat.week()).orElse(null);
        boolean opened = round != null && round.isPublished() && !round.getOpensOn().isAfter(now().toLocalDate());
        Exam exam = opened ? examOf(round) : null;
        Integer[] result = result(seat.attemptId());
        return new SeatView(seat.id(), seat.name(), seat.week(), seat.sessionAt(), sessionUrl(seat.sessionAt()),
                exam == null ? null : exam.getId(), exam == null ? null : exam.getTitle(),
                exam == null ? null : exam.getDurationMinutes(), round == null ? null : round.getClosesAt(),
                seat.attemptId() != null, result[0], result[1],
                round == null ? null : round.getOpensOn());
    }

    /** Học sinh tự xóa tên và số điện thoại của mình. */
    @Transactional
    public void cancel(UUID id) {
        jdbc.update("DELETE FROM campaign_seats WHERE id = ?", id);
    }

    /** Vé mở được đề của tập đó kể cả khi đề không mở cho khách. */
    @Transactional(readOnly = true)
    public boolean opens(UUID ticket, UUID examId) {
        return ticket != null && !jdbc.queryForList("""
                SELECT 1 FROM campaign_seats s JOIN campaign_rounds r ON r.week = s.week
                WHERE s.id = ? AND r.exam_id = ? AND r.published AND r.opens_on <= ?""", Integer.class, ticket, examId,
                java.sql.Date.valueOf(now().toLocalDate())).isEmpty();
    }

    /** Chỉ giữ lượt làm đầu tiên, để bài thầy chữa là bài làm thật lần đầu. */
    @Transactional
    public void started(UUID ticket, UUID attemptId) {
        jdbc.update("UPDATE campaign_seats SET attempt_id = ? WHERE id = ? AND attempt_id IS NULL", attemptId, ticket);
    }

    /* ── Quản trị ── */

    @Transactional(readOnly = true)
    public List<AdminSeat> listForAdmin() {
        return jdbc.query("""
                SELECT s.*, a.total_correct, a.total_questions, a.submitted_at FROM campaign_seats s
                LEFT JOIN guest_attempts a ON a.id = s.attempt_id ORDER BY s.created_at DESC LIMIT 1000""",
                (row, index) -> {
                    boolean submitted = row.getTimestamp("submitted_at") != null;
                    return new AdminSeat(row.getObject("id", UUID.class), row.getInt("week"), row.getString("name"),
                            row.getString("phone"), row.getString("school"), row.getString("source"),
                            row.getString("score_note"), local(row.getTimestamp("session_at")), row.getBoolean("attended"),
                            row.getObject("attempt_id") != null, submitted ? row.getInt("total_correct") : null,
                            submitted ? row.getInt("total_questions") : null, local(row.getTimestamp("created_at")));
                });
    }

    @Transactional
    public void attendance(UUID id, boolean attended) {
        if (jdbc.update("UPDATE campaign_seats SET attended = ? WHERE id = ?", attended, id) == 0) {
            throw missing();
        }
    }

    private Seat find(UUID id) {
        return jdbc.query("SELECT id, week, name, session_at, attempt_id FROM campaign_seats WHERE id = ?",
                (row, index) -> new Seat(row.getObject("id", UUID.class), row.getInt("week"), row.getString("name"),
                        local(row.getTimestamp("session_at")), row.getObject("attempt_id", UUID.class)), id)
                .stream().findFirst().orElseThrow(CampaignSeatService::missing);
    }

    private Exam examOf(CampaignRound round) {
        return round == null || round.getExamId() == null ? null : exams.findById(round.getExamId())
                .filter(exam -> exam.getStatus() == com.ice.iceenglish.modules.exams.enums.ExamStatus.PUBLISHED).orElse(null);
    }

    private Integer[] result(UUID attemptId) {
        return attemptId == null ? new Integer[2] : jdbc.query(
                "SELECT total_correct, total_questions FROM guest_attempts WHERE id = ? AND submitted_at IS NOT NULL",
                (row, index) -> new Integer[] { row.getInt(1), row.getInt(2) }, attemptId)
                .stream().findFirst().orElseGet(() -> new Integer[2]);
    }

    /** Phòng học dùng lại qua các tập: tập chưa điền thì lấy đường dẫn gần nhất trước đó. */
    private String sessionUrl(LocalDateTime sessionAt) {
        return sessionAt == null ? null : rounds.findAllByOrderByWeekDesc().stream()
                .filter(round -> round.getSessionUrl() != null && !round.getOpensOn().isAfter(sessionAt.toLocalDate()))
                .map(CampaignRound::getSessionUrl).findFirst().orElse(null);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS);
    }

    private static Timestamp timestamp(LocalDateTime value) {
        return value == null ? null : Timestamp.valueOf(value);
    }

    private static LocalDateTime local(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy vé này. Có thể vé đã được xóa.");
    }
}
