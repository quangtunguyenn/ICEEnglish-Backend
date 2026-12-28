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
import java.security.SecureRandom;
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

/** Phần học sinh dùng của chuỗi "Giả sử mai thi": bài của tuần, đua trường, link lớp. */
@Service
public class CampaignService {

    static final List<String> DEFAULT_SCHOOLS =
            List.of("Lý Thái Tổ", "Trịnh Hoài Đức", "Dĩ An", "Nguyễn Trãi", "Trần Văn Ơn");
    static final String OTHER_SCHOOL = "Trường khác";
    /** Từ câu thứ 5 mới đủ để tính Điểm giả sử. Bài ngắn hơn 5 câu thì làm hết là xong. */
    static final int MIN_ANSWERED = 5;
    static final int CLASS_GOAL = 20;
    static final int CLASSES_PER_WEEK = 3;
    private static final Pattern DEVICE = Pattern.compile("[A-Za-z0-9-]{16,64}");
    private static final Pattern CLASS_NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} ./-]{0,15}");
    private static final Set<String> TAKES_EXAM = Set.of("YES", "MAYBE", "NO");
    // Bỏ các ký tự dễ đọc nhầm vì mã lớp có thể được đọc cho nhau nghe.
    private static final String CODE_LETTERS = "abcdefghjkmnpqrstuvwxyz23456789";

    private final CampaignRoundRepository rounds;
    private final JdbcTemplate jdbc;
    private final SiteSettingsService site;
    private final CacheRegistry cacheRegistry;
    private final Clock serverClock;
    private final String secret;
    private final SecureRandom random = new SecureRandom();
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
        // Mới nhất đứng đầu. Tuần nào chưa kịp có bài mới thì bài gần nhất vẫn ở trên trang.
        List<CampaignRound> opened = opened(all, now);
        CampaignRound current = opened.isEmpty() ? null : opened.get(0);
        return new View(settings == null || !Boolean.TRUE.equals(settings.off()), schools, SchoolNames.others(schools),
                current == null ? null : Round.from(current, board(current, opened)), current != null && current.isCounting(now),
                all.stream().filter(CampaignRound::isPublished).map(CampaignRound::getOpensOn)
                        .filter(day -> day.isAfter(now.toLocalDate())).min(Comparator.naturalOrder()).orElse(null),
                nextSession(all, now),
                opened.stream().skip(1).map(r -> new PastRound(r.getWeek(), r.getOpensOn(), r.getTitle(), r.getTopic(),
                        r.getQuestionCount(), r.getWinner())).toList());
    }

    private static List<CampaignRound> opened(List<CampaignRound> all, LocalDateTime now) {
        return all.stream().filter(round -> round.isPublished() && !round.getOpensOn().isAfter(now.toLocalDate()))
                .sorted(Comparator.comparing(CampaignRound::getOpensOn).reversed()).toList();
    }

    /** Hiện con số thật từ bạn đầu tiên. Trường vừa thắng tập liền trước vẫn được đếm nhưng không xếp hạng. */
    private Board board(CampaignRound round, List<CampaignRound> opened) {
        String resting = opened.stream().filter(item -> item.getOpensOn().isBefore(round.getOpensOn())).findFirst()
                .map(CampaignRound::getWinner).orElse(null);
        List<SchoolCount> all = schoolStats(round);
        return new Board(all.stream().filter(item -> !item.school().equals(OTHER_SCHOOL) && !item.school().equals(resting)).toList(),
                countOf(all, OTHER_SCHOOL), resting, countOf(all, resting), all.stream().mapToLong(SchoolCount::count).sum());
    }

    private static long countOf(List<SchoolCount> all, String school) {
        return all.stream().filter(item -> item.school().equals(school)).mapToLong(SchoolCount::count).sum();
    }

    /** Buổi chữa đề gần nhất còn chưa diễn ra; tuần đánh dấu nghỉ thì bỏ qua. */
    static LocalDateTime nextSession(List<CampaignRound> all, LocalDateTime now) {
        return roundOfNextSession(all, now).map(CampaignRound::getSessionAt).orElse(null);
    }

    /** Tuần của buổi chữa sắp tới. Bản nháp không tính, vì ngày trong đó chưa phải lời hẹn. */
    static Optional<CampaignRound> roundOfNextSession(List<CampaignRound> all, LocalDateTime now) {
        return all.stream().filter(round -> round.isPublished() && round.getSessionAt() != null && round.getSessionAt().isAfter(now))
                .min(Comparator.comparing(CampaignRound::getSessionAt).thenComparing(round -> round.getExamId() == null)
                        .thenComparing(CampaignRound::getOpensOn));
    }

    public Round round(int week) {
        CampaignRound round = openRound(week);
        return Round.from(round, board(round, opened(rounds.findAllByOrderByWeekDesc(), now())));
    }

    /**
     * Mỗi máy (hoặc mỗi tài khoản) một lượt mỗi tuần. Làm thêm câu thì cập nhật bài, còn trường và thứ tự giữ như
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
        Optional<ClassView> classRoom = findClass(input.classCode(), round);
        String asked = input.school() == null ? "" : input.school().trim();
        String known = SchoolNames.match(asked, schools);
        String typed = known != null || asked.equals(OTHER_SCHOOL) ? null : schoolName(asked);
        String takesExam = input.takesExam() != null && TAKES_EXAM.contains(input.takesExam()) ? input.takesExam() : null;
        int seconds = Math.max(0, Math.min(input.seconds() == null ? 0 : input.seconds(), 86_400));
        jdbc.update("""
                INSERT INTO campaign_entries (week, participant, school, other_school, takes_exam, answers, answered,
                    correct, seconds, class_code, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (week, participant) DO UPDATE SET
                    answers = CASE WHEN EXCLUDED.answered > campaign_entries.answered THEN EXCLUDED.answers ELSE campaign_entries.answers END,
                    correct = CASE WHEN EXCLUDED.answered > campaign_entries.answered THEN EXCLUDED.correct ELSE campaign_entries.correct END,
                    seconds = CASE WHEN EXCLUDED.answered > campaign_entries.answered THEN EXCLUDED.seconds ELSE campaign_entries.seconds END,
                    answered = GREATEST(EXCLUDED.answered, campaign_entries.answered),
                    takes_exam = COALESCE(EXCLUDED.takes_exam, campaign_entries.takes_exam),
                    class_code = COALESCE(campaign_entries.class_code, EXCLUDED.class_code)""",
                round.getWeek(), participant, known == null ? OTHER_SCHOOL : known, typed, takesExam, answers, answered, correct,
                seconds, classRoom.map(ClassView::code).orElse(null), Timestamp.valueOf(now()));
        return receipt(round, participant);
    }

    private Receipt receipt(CampaignRound round, String participant) {
        Board board = board(round, opened(rounds.findAllByOrderByWeekDesc(), now()));
        return jdbc.query("""
                SELECT mine.school, mine.class_code, (SELECT count(*) FROM campaign_entries e WHERE e.week = mine.week
                        AND e.school = mine.school AND e.created_at <= mine.created_at) AS position
                FROM campaign_entries mine WHERE mine.week = ? AND mine.participant = ?""",
                (row, index) -> new Receipt(round.isCounting(now()), row.getString("school"), row.getLong("position"),
                        findClass(row.getString("class_code"), round).orElse(null), board),
                round.getWeek(), participant).get(0);
    }

    /** Câu muốn hỏi thầy trong buổi chữa, chỉ dành cho bạn đã làm bài của tuần. */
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
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Bạn làm bài của tuần trước rồi gửi câu hỏi nhé.");
        }
    }

    /* ── Link lớp ── */

    /** Hai bạn cùng tạo một lớp thì nhận chung một link, để cả lớp không bị tách đôi. */
    @Transactional
    public ClassView createClass(ClassRequest input, String username) {
        List<String> schools = schools(site.current().info().campaign());
        String asked = input.school() == null ? "" : input.school().trim();
        String known = SchoolNames.match(asked, schools);
        String school = known == null ? schoolName(asked) : known;
        if (school == null || school.equals(OTHER_SCHOOL)) {
            throw AccountRules.badRequest("Bạn chọn hoặc gõ tên trường của lớp nhé.");
        }
        String name = input.name() == null ? "" : input.name().trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT)
                .replaceFirst("^LỚP ", "");
        // "12 A5" và "12A5" là một lớp.
        name = name.replaceFirst("^(1[0-2]) (?=\\p{L})", "$1");
        if (!CLASS_NAME.matcher(name).matches()) {
            throw AccountRules.badRequest("Tên lớp ngắn gọn thôi, ví dụ 12A5.");
        }
        jdbc.update("INSERT INTO campaign_classes (code, school, name, created_at) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT (school, name) DO NOTHING", newCode(), school, name, Timestamp.valueOf(now()));
        String code = jdbc.queryForObject("SELECT code FROM campaign_classes WHERE school = ? AND name = ?",
                String.class, school, name);
        if (input.week() != null && (username != null || input.device() != null)) {
            jdbc.update("UPDATE campaign_entries SET class_code = ? WHERE week = ? AND participant = ? AND class_code IS NULL",
                    code, input.week(), participant(input.device(), username));
        }
        return classRoom(code);
    }

    public ClassView classRoom(String code) {
        return findClass(code, currentRound().orElse(null))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy lớp này."));
    }

    private Optional<ClassView> findClass(String code, CampaignRound round) {
        if (code == null || !code.matches("[a-z0-9]{6,12}")) {
            return Optional.empty();
        }
        return jdbc.query("SELECT code, school, name FROM campaign_classes WHERE code = ?", (row, index) -> {
            long count = round == null ? 0 : jdbc.queryForObject("SELECT count(*) FROM campaign_entries "
                    + "WHERE class_code = ? AND week = ? AND created_at < ?", Long.class, code, round.getWeek(),
                    Timestamp.valueOf(round.closesAt()));
            Integer place = null;
            if (count >= CLASS_GOAL) {
                List<ClassStats> reached = classStats(round).stream().filter(item -> item.reachedAt() != null)
                        .sorted(Comparator.comparing(ClassStats::reachedAt)).toList();
                for (int i = 0; i < reached.size(); i++) {
                    if (reached.get(i).code().equals(code)) {
                        place = i + 1;
                    }
                }
            }
            return new ClassView(row.getString("code"), row.getString("school"), row.getString("name"), count,
                    CLASS_GOAL, place, CLASSES_PER_WEEK);
        }, code).stream().findFirst();
    }

    List<ClassStats> classStats(CampaignRound round) {
        return jdbc.query("""
                SELECT c.code, c.school, c.name, count(*) AS total,
                       (array_agg(e.created_at ORDER BY e.created_at))[?] AS reached_at
                FROM campaign_entries e JOIN campaign_classes c ON c.code = e.class_code
                WHERE e.week = ? AND e.created_at < ? GROUP BY c.code, c.school, c.name ORDER BY total DESC, reached_at, c.name""",
                (row, index) -> new ClassStats(row.getString("code"), row.getString("school"), row.getString("name"),
                        row.getLong("total"), row.getTimestamp("reached_at") == null ? null
                                : row.getTimestamp("reached_at").toLocalDateTime()),
                CLASS_GOAL, round.getWeek(), Timestamp.valueOf(round.closesAt()));
    }

    /** Số bạn của từng trường tới giờ khóa sổ. Tên học sinh tự gõ mà nay đã có trong danh sách thì cộng vào trường đó. */
    List<SchoolCount> schoolStats(CampaignRound round) {
        List<String> listed = schools(site.current().info().campaign());
        Map<String, Long> totals = new HashMap<>();
        jdbc.query("SELECT school, other_school, count(*) AS total FROM campaign_entries WHERE week = ? AND created_at < ? "
                + "GROUP BY school, other_school", row -> {
                    String known = SchoolNames.match(row.getString("other_school"), listed);
                    totals.merge(known == null ? row.getString("school") : known, row.getLong("total"), Long::sum);
                }, round.getWeek(), Timestamp.valueOf(round.closesAt()));
        return ranked(totals);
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
                }, round.getWeek(), Timestamp.valueOf(round.closesAt()));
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

    static LocalDateTime defaultSession(CampaignRound round) {
        return round.closesAt().toLocalDate().atTime(20, 0);
    }

    static List<String> schools(Campaign settings) {
        return settings == null || settings.schools() == null || settings.schools().isEmpty() ? DEFAULT_SCHOOLS : settings.schools();
    }

    private String newCode() {
        StringBuilder code = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            code.append(CODE_LETTERS.charAt(random.nextInt(CODE_LETTERS.length())));
        }
        return code.toString();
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
