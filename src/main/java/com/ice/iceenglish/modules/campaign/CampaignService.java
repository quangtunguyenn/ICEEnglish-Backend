package com.ice.iceenglish.modules.campaign;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.ice.iceenglish.core.cache.CacheRegistry;
import com.ice.iceenglish.modules.account.AccountRules;
import com.ice.iceenglish.modules.campaign.CampaignDtos.*;
import com.ice.iceenglish.modules.site.SiteInfo.Campaign;
import com.ice.iceenglish.modules.site.SiteSettingsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Phần học sinh dùng của chuỗi "Giả sử mai thi": bài của từng tập và đua trường. */
@Service
public class CampaignService {

    static final List<String> DEFAULT_SCHOOLS =
            List.of("Lý Thái Tổ", "Trịnh Hoài Đức", "Dĩ An", "Nguyễn Trãi", "Trần Văn Ơn");
    static final String OTHER_SCHOOL = "Trường khác";
    /** Từ câu thứ 5 mới đủ để tính Điểm giả sử. Bài ngắn hơn 5 câu thì làm hết là xong. */
    static final int MIN_ANSWERED = 5;
    private static final Pattern DEVICE = Pattern.compile("[A-Za-z0-9-]{16,64}");
    private static final Set<String> TAKES_EXAM = Set.of("YES", "MAYBE", "NO");

    private final CampaignRoundRepository rounds;
    private final JdbcTemplate jdbc;
    private final SiteSettingsService site;
    private final CacheRegistry cacheRegistry;
    private final Clock serverClock;
    private final String secret;
    // Một video lan nhanh thì hàng trăm bạn mở trang cùng lúc, nên con số được phép trễ vài chục giây.
    private final Cache<String, View> cache = Caffeine.newBuilder().maximumSize(1).expireAfterWrite(Duration.ofSeconds(20)).build();

    public CampaignService(CampaignRoundRepository rounds, JdbcTemplate jdbc, SiteSettingsService site,
            CacheRegistry cacheRegistry, Clock serverClock, @Value("${application.security.jwt.secret-key}") String secret) {
        this.rounds = rounds;
        this.jdbc = jdbc;
        this.site = site;
        this.cacheRegistry = cacheRegistry;
        this.serverClock = serverClock;
        this.secret = secret;
    }

    public View view() {
        return cacheRegistry.getOrLoad(cache, "campaign", this::loadView);
    }

    void evictView() {
        cacheRegistry.evictAfterCommit(cache);
    }

    private View loadView() {
        LocalDateTime now = now();
        Campaign settings = site.current().info().campaign();
        List<String> schools = schools(settings);
        List<CampaignRound> all = rounds.findAllByOrderByWeekDesc();
        // Mới nhất đứng đầu. Chưa kịp có tập mới thì bài gần nhất vẫn ở trên trang.
        List<CampaignRound> opened = opened(all, now);
        CampaignRound current = opened.isEmpty() ? null : opened.get(0);
        Map<Integer, Standing> standings = standings(opened);
        Standing latest = current == null ? null : standings.get(current.getWeek());
        return new View(settings == null || !Boolean.TRUE.equals(settings.off()), schools, SchoolNames.others(schools),
                current == null ? null : Round.from(current, latest.winner(), latest.board()), current != null && current.isCounting(now),
                all.stream().filter(CampaignRound::isPublished).map(CampaignRound::getOpensOn)
                        .filter(day -> day.isAfter(now.toLocalDate())).min(Comparator.naturalOrder()).orElse(null),
                nextSession(all, now),
                opened.stream().skip(1).map(r -> new PastRound(r.getWeek(), r.getOpensOn(), r.getTitle(), r.getTopic(),
                        r.getQuestionCount(), standings.get(r.getWeek()).winner())).toList());
    }

    private static List<CampaignRound> opened(List<CampaignRound> all, LocalDateTime now) {
        return all.stream().filter(round -> round.isPublished() && !round.getOpensOn().isAfter(now.toLocalDate()))
                .sorted(Comparator.comparing(CampaignRound::getOpensOn).reversed()).toList();
    }

    private static long countOf(List<SchoolCount> all, String school) {
        return all.stream().filter(item -> item.school().equals(school)).mapToLong(SchoolCount::count).sum();
    }

    /** Buổi chữa chung gần nhất còn chưa diễn ra; tập không có buổi chữa thì bỏ qua. */
    static LocalDateTime nextSession(List<CampaignRound> all, LocalDateTime now) {
        return roundOfNextSession(all, now).map(CampaignRound::getSessionAt).orElse(null);
    }

    /** Tập của buổi chữa sắp tới. Bản nháp không tính, vì ngày trong đó chưa phải lời hẹn. */
    static Optional<CampaignRound> roundOfNextSession(List<CampaignRound> all, LocalDateTime now) {
        return all.stream().filter(round -> round.isPublished() && round.getSessionAt() != null && round.getSessionAt().isAfter(now))
                .min(Comparator.comparing(CampaignRound::getSessionAt).thenComparing(round -> round.getExamId() == null)
                        .thenComparing(CampaignRound::getOpensOn));
    }

    public Round round(int week) {
        CampaignRound round = openRound(week);
        Standing standing = standing(round);
        return Round.from(round, standing.winner(), standing.board());
    }

    /**
     * Mỗi máy (hoặc mỗi tài khoản) một lượt mỗi tập. Làm thêm câu thì cập nhật bài, còn trường và thứ tự giữ như
     * lần đầu để không ai đổi trường cộng thêm lượt.
     */
    @Transactional
    public Receipt answer(EntryRequest input, String username) {
        CampaignRound round = openRound(input.week());
        String answers = input.answers() == null ? "" : input.answers().trim().toUpperCase(Locale.ROOT);
        List<Question> questions = round.readContent().questions();
        if (answers.length() != questions.size() || !answers.matches("[ABCD-]+")) {
            throw AccountRules.badRequest("Bài gửi lên chưa đúng. Bạn tải lại trang rồi thử lại nhé.");
        }
        int answered = (int) answers.chars().filter(letter -> letter != '-').count();
        int needed = Math.min(MIN_ANSWERED, questions.size());
        if (answered < needed) {
            throw AccountRules.badRequest("Bạn làm ít nhất " + needed + " câu rồi xem kết quả nhé.");
        }
        int correct = 0;
        for (int i = 0; i < questions.size(); i++) {
            if (questions.get(i).answer().charAt(0) == answers.charAt(i)) {
                correct++;
            }
        }
        String participant = participant(input.device(), username);
        List<String> schools = schools(site.current().info().campaign());
        String asked = input.school() == null ? "" : input.school().trim();
        String known = SchoolNames.match(asked, schools);
        String typed = known != null || asked.equals(OTHER_SCHOOL) ? null : schoolName(asked);
        String takesExam = input.takesExam() != null && TAKES_EXAM.contains(input.takesExam()) ? input.takesExam() : null;
        int seconds = Math.max(0, Math.min(input.seconds() == null ? 0 : input.seconds(), 86_400));
        jdbc.update("""
                INSERT INTO campaign_entries (week, participant, school, other_school, takes_exam, answers, answered,
                    correct, seconds, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (week, participant) DO UPDATE SET
                    answers = CASE WHEN EXCLUDED.answered > campaign_entries.answered THEN EXCLUDED.answers ELSE campaign_entries.answers END,
                    correct = CASE WHEN EXCLUDED.answered > campaign_entries.answered THEN EXCLUDED.correct ELSE campaign_entries.correct END,
                    seconds = CASE WHEN EXCLUDED.answered > campaign_entries.answered THEN EXCLUDED.seconds ELSE campaign_entries.seconds END,
                    answered = GREATEST(EXCLUDED.answered, campaign_entries.answered),
                    takes_exam = COALESCE(EXCLUDED.takes_exam, campaign_entries.takes_exam)""",
                round.getWeek(), participant, known == null ? OTHER_SCHOOL : known, typed, takesExam, answers, answered, correct,
                seconds, Timestamp.valueOf(now()));
        return receipt(round, participant);
    }

    private Receipt receipt(CampaignRound round, String participant) {
        Board board = standing(round).board();
        return jdbc.query("""
                SELECT mine.school, (SELECT count(*) FROM campaign_entries e WHERE e.week = mine.week
                        AND e.school = mine.school AND e.created_at <= mine.created_at) AS position
                FROM campaign_entries mine WHERE mine.week = ? AND mine.participant = ?""",
                (row, index) -> new Receipt(round.isCounting(now()), row.getString("school"), row.getLong("position"), board),
                round.getWeek(), participant).get(0);
    }

    /** Câu muốn hỏi thầy, chỉ dành cho bạn đã làm bài của tập. */
    @Transactional
    public void askTeacher(TeacherQuestionRequest input, String username) {
        String question = AccountRules.note(input.question(), 200);
        if (question == null) {
            throw AccountRules.badRequest("Bạn viết câu muốn hỏi vào ô trước nhé.");
        }
        int saved = input.week() == null ? 0 : jdbc.update(
                "UPDATE campaign_entries SET teacher_question = ? WHERE week = ? AND participant = ?",
                question, input.week(), participant(input.device(), username));
        if (saved == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Bạn làm bài của tập này trước rồi gửi câu hỏi nhé.");
        }
    }

    /**
     * Số bạn từng trường của mọi tập, tính tới giờ khóa sổ của tập đó. Tên học sinh tự gõ mà nay đã có trong danh sách
     * thì cộng vào trường đó.
     */
    private Map<Integer, List<SchoolCount>> schoolStats() {
        List<String> listed = schools(site.current().info().campaign());
        Map<Integer, Map<String, Long>> totals = new HashMap<>();
        jdbc.query("SELECT e.week, e.school, e.other_school, count(*) AS total FROM campaign_entries e "
                + "JOIN campaign_rounds r ON r.week = e.week WHERE e.created_at < r.closes_at GROUP BY e.week, e.school, e.other_school", row -> {
                    String known = SchoolNames.match(row.getString("other_school"), listed);
                    totals.computeIfAbsent(row.getInt("week"), week -> new HashMap<>())
                            .merge(known == null ? row.getString("school") : known, row.getLong("total"), Long::sum);
                });
        Map<Integer, List<SchoolCount>> stats = new HashMap<>();
        totals.forEach((week, schools) -> stats.put(week, ranked(schools)));
        return stats;
    }

    /** {@code resting}: trường thắng tập liền trước. {@code winner}: trường được vinh danh, chỉ có sau khi khóa sổ. */
    record Standing(List<SchoolCount> counts, String resting, String winner) {
        Board board() {
            return new Board(counts.stream().filter(item -> !item.school().equals(OTHER_SCHOOL) && !item.school().equals(resting)).toList(),
                    countOf(counts, OTHER_SCHOOL), resting, countOf(counts, resting), counts.stream().mapToLong(SchoolCount::count).sum());
        }
    }

    /** Đi từ tập cũ tới tập mới, vì trường thắng tập này là trường lên sóng của tập sau. */
    private Map<Integer, Standing> standings(List<CampaignRound> openedNewestFirst) {
        Map<Integer, List<SchoolCount>> stats = schoolStats();
        Map<Integer, Standing> standings = new HashMap<>();
        String resting = null;
        for (int i = openedNewestFirst.size() - 1; i >= 0; i--) {
            CampaignRound round = openedNewestFirst.get(i);
            List<SchoolCount> counts = stats.getOrDefault(round.getWeek(), List.of());
            String winner = round.getWinner() != null ? round.getWinner() : now().isBefore(round.getClosesAt()) ? null : leader(counts, resting);
            standings.put(round.getWeek(), new Standing(counts, resting, winner));
            resting = winner;
        }
        return standings;
    }

    /** Bằng nhau thì để trống, ICE chọn trong trang quản trị. */
    private static String leader(List<SchoolCount> counts, String resting) {
        List<SchoolCount> racing = counts.stream().filter(item -> !item.school().equals(OTHER_SCHOOL) && !item.school().equals(resting)).toList();
        return racing.isEmpty() || (racing.size() > 1 && racing.get(1).count() == racing.get(0).count()) ? null : racing.get(0).school();
    }

    /** Tập chưa mở thì chưa có ai làm và chưa biết trường nào nghỉ. */
    Standing standing(CampaignRound round) {
        return standings(opened(rounds.findAllByOrderByWeekDesc(), now())).getOrDefault(round.getWeek(), new Standing(List.of(), null, round.getWinner()));
    }

    /** Các tên tự gõ chưa nhận ra, gộp những cách viết giống nhau. Chỉ quản trị viên thấy, vì là chữ tự do. */
    List<SchoolCount> otherSchoolStats(CampaignRound round) {
        List<String> listed = schools(site.current().info().campaign());
        Map<String, String> labels = new HashMap<>();
        Map<String, Long> totals = new HashMap<>();
        jdbc.query("SELECT other_school, count(*) AS total FROM campaign_entries WHERE week = ? AND created_at < ? "
                + "AND other_school IS NOT NULL GROUP BY other_school ORDER BY total DESC, other_school", row -> {
                    String typed = row.getString("other_school");
                    if (SchoolNames.match(typed, listed) == null) {
                        String key = SchoolNames.key(typed);
                        totals.merge(labels.computeIfAbsent(key.isEmpty() ? typed : key, unused -> typed), row.getLong("total"), Long::sum);
                    }
                }, round.getWeek(), Timestamp.valueOf(round.getClosesAt()));
        return ranked(totals);
    }

    private static List<SchoolCount> ranked(Map<String, Long> totals) {
        return totals.entrySet().stream().map(item -> new SchoolCount(item.getKey(), item.getValue()))
                .sorted(Comparator.comparing(SchoolCount::count).reversed().thenComparing(SchoolCount::school)).toList();
    }

    Optional<CampaignRound> currentRound() {
        LocalDateTime now = now();
        return rounds.findAllByOrderByWeekDesc().stream()
                .filter(round -> round.isPublished() && !round.getOpensOn().isAfter(now.toLocalDate()))
                .max(Comparator.comparing(CampaignRound::getOpensOn));
    }

    private CampaignRound openRound(Integer week) {
        return (week == null ? Optional.<CampaignRound>empty() : rounds.findById(week))
                .filter(round -> round.isPublished() && !round.getOpensOn().isAfter(now().toLocalDate()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bài này chưa mở."));
    }

    LocalDateTime now() {
        return LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS);
    }

    static List<String> schools(Campaign settings) {
        return settings == null || settings.schools() == null || settings.schools().isEmpty() ? DEFAULT_SCHOOLS : settings.schools();
    }

    /** Mã băm một chiều của máy hoặc tài khoản, để không lần ngược ra ai đã làm bài nào. */
    private String participant(String device, String username) {
        if (username == null && (device == null || !DEVICE.matcher(device).matches())) {
            throw AccountRules.badRequest("Trình duyệt chưa gửi đủ thông tin. Bạn tải lại trang rồi thử lại nhé.");
        }
        String raw = secret + "|campaign|" + (username == null ? "device:" + device : "account:" + username);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String schoolName(String raw) {
        String name = raw == null ? "" : raw.replaceAll("[^\\p{L}\\p{M}\\p{N} .,'-]", "").replaceAll("\\s+", " ").trim();
        return name.isEmpty() ? null : name.substring(0, Math.min(80, name.length()));
    }
}
