package com.ice.iceenglish.modules.campaign;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.ice.iceenglish.core.cache.CacheRegistry;
import com.ice.iceenglish.modules.account.AccountRules;
import com.ice.iceenglish.modules.campaign.CampaignDtos.AdminRound;
import com.ice.iceenglish.modules.campaign.CampaignDtos.EntryRequest;
import com.ice.iceenglish.modules.campaign.CampaignDtos.Idea;
import com.ice.iceenglish.modules.campaign.CampaignDtos.IdeaRequest;
import com.ice.iceenglish.modules.campaign.CampaignDtos.ImportResult;
import com.ice.iceenglish.modules.campaign.CampaignDtos.Receipt;
import com.ice.iceenglish.modules.campaign.CampaignDtos.Round;
import com.ice.iceenglish.modules.campaign.CampaignDtos.RoundRequest;
import com.ice.iceenglish.modules.campaign.CampaignDtos.SchoolCount;
import com.ice.iceenglish.modules.campaign.CampaignDtos.SchoolStats;
import com.ice.iceenglish.modules.campaign.CampaignDtos.View;
import com.ice.iceenglish.modules.site.SiteInfo.Campaign;
import com.ice.iceenglish.modules.site.SiteSettingsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Chuỗi "Giả sử": mỗi tuần một câu hỏi, đếm số bạn tham gia theo trường. */
@Service
public class CampaignService {

    static final List<String> DEFAULT_SCHOOLS =
            List.of("Lý Thái Tổ", "Trịnh Hoài Đức", "Dĩ An", "Nguyễn Trãi", "Trần Văn Ơn");
    static final String OTHER_SCHOOL = "Trường khác";

    private static final int MAX_WEEK = 60;
    private static final Pattern DEVICE = Pattern.compile("[A-Za-z0-9-]{16,64}");
    private static final Set<String> VIDEO_HOSTS =
            Set.of("tiktok.com", "facebook.com", "fb.watch", "youtube.com", "youtu.be");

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

    private View loadView() {
        LocalDate today = LocalDate.now(serverClock);
        Campaign settings = site.current().info().campaign();
        List<String> schools = schools(settings);
        List<CampaignRound> ready = rounds.findAllByOrderByWeekDesc().stream()
                .filter(round -> round.isPublished() && round.isComplete()).toList();
        // Mới nhất đứng đầu. Tuần nào chưa kịp có câu mới thì câu gần nhất vẫn ở trên trang.
        List<CampaignRound> opened = ready.stream().filter(round -> !round.getOpensOn().isAfter(today)).toList();
        CampaignRound current = opened.isEmpty() ? null : opened.get(0);
        List<SchoolStats> stats = current == null ? List.of() : stats(current.getWeek());
        List<SchoolCount> standings = schools.stream()
                .map(school -> new SchoolCount(school, countOf(stats, school))).toList();
        return new View(settings == null || !Boolean.TRUE.equals(settings.off()), schools,
                settings == null ? null : settings.examId(),
                current == null ? null : Round.from(current), current != null && current.isCounting(today), standings,
                stats.stream().mapToLong(SchoolStats::count).sum(),
                opened.size() < 2 ? null : opened.get(1).getWinner(),
                ready.stream().map(CampaignRound::getOpensOn).filter(day -> day.isAfter(today)).min(LocalDate::compareTo).orElse(null),
                opened.stream().skip(1).map(Round::from).toList());
    }

    /** Mỗi máy (hoặc mỗi tài khoản) một lượt mỗi tuần; gửi lại vẫn trả về lượt đầu tiên. */
    @Transactional
    public Receipt answer(EntryRequest input, String username) {
        CampaignRound round = openRound(input.week());
        String choice = choice(input.choice());
        if (choice == null) {
            throw AccountRules.badRequest("Bạn chọn một đáp án A, B, C hoặc D nhé.");
        }
        String participant = participant(input.device(), username);
        List<String> schools = schools(site.current().info().campaign());
        String asked = input.school() == null ? "" : input.school().trim();
        boolean listed = schools.contains(asked);
        String school = listed ? asked : OTHER_SCHOOL;
        String typed = listed || asked.equals(OTHER_SCHOOL) ? null : schoolName(asked);
        if (round.isCounting(LocalDate.now(serverClock))) {
            jdbc.update("""
                    INSERT INTO campaign_entries (week, participant, school, other_school, choice, correct, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (week, participant) DO NOTHING""",
                    round.getWeek(), participant, school, typed, choice, choice.equals(round.getAnswer()),
                    Timestamp.valueOf(LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS)));
        }
        List<SchoolStats> stats = stats(round.getWeek());
        long total = stats.stream().mapToLong(SchoolStats::count).sum();
        return jdbc.query("""
                SELECT mine.school, (SELECT count(*) FROM campaign_entries e WHERE e.week = mine.week
                        AND e.school = mine.school AND e.created_at <= mine.created_at) AS position
                FROM campaign_entries mine WHERE mine.week = ? AND mine.participant = ?""",
                (row, index) -> new Receipt(true, row.getString("school"), row.getLong("position"),
                        countOf(stats, row.getString("school")), total),
                round.getWeek(), participant).stream().findFirst()
                .orElseGet(() -> new Receipt(false, school, 0, countOf(stats, school), total));
    }

    /** Góp tình huống cho tập sau, chỉ dành cho bạn đã giải câu của tuần. */
    @Transactional
    public void suggest(IdeaRequest input, String username) {
        String idea = AccountRules.note(input.idea(), 200);
        if (idea == null) {
            throw AccountRules.badRequest("Bạn viết tình huống vào ô trước nhé.");
        }
        int saved = jdbc.update("UPDATE campaign_entries SET idea = ? WHERE week = ? AND participant = ?",
                idea, input.week(), participant(input.device(), username));
        if (saved == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Bạn giải câu của tuần trước rồi góp tình huống nhé.");
        }
    }

    /* ── Quản trị ── */

    @Transactional(readOnly = true)
    public List<AdminRound> listForAdmin() {
        return rounds.findAllByOrderByWeekDesc().stream().map(this::toAdmin).toList();
    }

    @Transactional
    public AdminRound save(int week, RoundRequest input) {
        CampaignRound round = rounds.findById(week).orElseGet(() -> newRound(week));
        apply(round, input);
        CampaignRound saved = rounds.save(round);
        cacheRegistry.evictAfterCommit(cache);
        return toAdmin(saved);
    }

    /** Nạp lịch từ tệp: thêm tuần mới, điền tuần còn trống, không đụng vào tuần đã duyệt đăng. */
    @Transactional
    public ImportResult importRounds(List<RoundRequest> input) {
        if (input == null || input.isEmpty() || input.size() > MAX_WEEK) {
            throw AccountRules.badRequest("Tệp lịch chưa đúng định dạng.");
        }
        int added = 0;
        int updated = 0;
        int skipped = 0;
        for (RoundRequest item : input) {
            if (item.week() == null) {
                throw AccountRules.badRequest("Tệp lịch chưa đúng định dạng.");
            }
            CampaignRound known = rounds.findById(item.week()).orElse(null);
            if (known != null && known.isPublished()) {
                skipped++;
                continue;
            }
            CampaignRound round = known == null ? newRound(item.week()) : known;
            apply(round, item);
            round.setPublished(false);
            rounds.save(round);
            if (known == null) {
                added++;
            } else {
                updated++;
            }
        }
        cacheRegistry.evictAfterCommit(cache);
        return new ImportResult(added, updated, skipped);
    }

    @Transactional
    public void delete(int week) {
        Long entries = jdbc.queryForObject("SELECT count(*) FROM campaign_entries WHERE week = ?", Long.class, week);
        if (entries != null && entries > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Tuần này đã có " + entries + " bạn tham gia nên không xóa được. Bạn có thể bỏ duyệt để ẩn đi.");
        }
        rounds.deleteById(week);
        cacheRegistry.evictAfterCommit(cache);
    }

    private static CampaignRound newRound(int week) {
        if (week < 1 || week > MAX_WEEK) {
            throw AccountRules.badRequest("Số tuần từ 1 đến " + MAX_WEEK + ".");
        }
        CampaignRound round = new CampaignRound();
        round.setWeek(week);
        return round;
    }

    private void apply(CampaignRound round, RoundRequest input) {
        if (input.opensOn() == null) {
            throw AccountRules.badRequest("Chọn ngày mở câu hỏi.");
        }
        String situation = text(input.situation(), 160, "Tình huống");
        if (situation == null) {
            throw AccountRules.badRequest("Điền tình huống “Giả sử” của tuần.");
        }
        List<String> options = input.options() == null ? List.of() : input.options();
        round.setOpensOn(input.opensOn());
        round.setSituation(situation);
        round.setTopic(text(input.topic(), 120, "Kiến thức đi kèm"));
        round.setQuestion(text(input.question(), 2000, "Câu hỏi"));
        round.setOptionA(option(options, 0));
        round.setOptionB(option(options, 1));
        round.setOptionC(option(options, 2));
        round.setOptionD(option(options, 3));
        round.setAnswer(choice(input.answer()));
        round.setExplanation(text(input.explanation(), 2000, "Lời giải"));
        round.setVideoUrl(videoUrl(input.videoUrl()));
        round.setFromAca(Boolean.TRUE.equals(input.aca()));
        round.setPublished(Boolean.TRUE.equals(input.published()));
        round.setWinner(text(input.winner(), 80, "Trường lên sóng"));
        round.setUpdatedAt(LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS));
        if (round.isPublished() && !round.isComplete()) {
            throw AccountRules.badRequest("Điền đủ câu hỏi, bốn lựa chọn, đáp án và lời giải rồi mới đăng được.");
        }
    }

    private AdminRound toAdmin(CampaignRound r) {
        List<String> others = jdbc.queryForList("""
                SELECT other_school FROM campaign_entries WHERE week = ? AND other_school IS NOT NULL
                GROUP BY other_school ORDER BY count(*) DESC, other_school LIMIT 20""", String.class, r.getWeek());
        List<Idea> ideas = jdbc.query("""
                SELECT school, idea, created_at FROM campaign_entries WHERE week = ? AND idea IS NOT NULL
                ORDER BY created_at DESC LIMIT 60""", (row, index) -> new Idea(row.getString("school"), row.getString("idea"),
                row.getTimestamp("created_at").toLocalDateTime()), r.getWeek());
        return new AdminRound(r.getWeek(), r.getOpensOn(), r.countsUntil(), r.getSituation(), r.getTopic(), r.getQuestion(),
                Arrays.asList(r.getOptionA(), r.getOptionB(), r.getOptionC(), r.getOptionD()), r.getAnswer(),
                r.getExplanation(), r.getVideoUrl(), r.isFromAca(), r.isPublished(), r.isComplete(), r.getWinner(),
                stats(r.getWeek()), others, ideas);
    }

    private CampaignRound openRound(Integer week) {
        return (week == null ? Optional.<CampaignRound>empty() : rounds.findById(week))
                .filter(round -> round.isPublished() && round.isComplete()
                        && !round.getOpensOn().isAfter(LocalDate.now(serverClock)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Câu hỏi này chưa mở."));
    }

    private List<SchoolStats> stats(int week) {
        return jdbc.query("""
                SELECT school, count(*) AS total, count(*) FILTER (WHERE correct) AS right_answers
                FROM campaign_entries WHERE week = ? GROUP BY school ORDER BY total DESC, school""",
                (row, index) -> new SchoolStats(row.getString("school"), row.getLong("total"), row.getLong("right_answers")), week);
    }

    private static long countOf(List<SchoolStats> stats, String school) {
        return stats.stream().filter(item -> item.school().equals(school)).mapToLong(SchoolStats::count).findFirst().orElse(0);
    }

    static List<String> schools(Campaign settings) {
        return settings == null || settings.schools() == null || settings.schools().isEmpty() ? DEFAULT_SCHOOLS : settings.schools();
    }

    /** Mã băm một chiều của máy hoặc tài khoản, để không lần ngược ra ai đã chọn gì. */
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

    private static String choice(String raw) {
        String choice = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        return choice.matches("[ABCD]") ? choice : null;
    }

    private static String schoolName(String raw) {
        String name = raw.replaceAll("[^\\p{L}\\p{M}\\p{N} .,'-]", "").replaceAll("\\s+", " ").trim();
        return name.isEmpty() ? null : name.substring(0, Math.min(80, name.length()));
    }

    private static String option(List<String> options, int index) {
        return index < options.size() ? text(options.get(index), 400, "Lựa chọn " + "ABCD".charAt(index)) : null;
    }

    private static String videoUrl(String raw) {
        String url = text(raw, 300, "Đường dẫn video");
        if (url == null) {
            return null;
        }
        try {
            URI uri = URI.create(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if ("https".equals(uri.getScheme())
                    && VIDEO_HOSTS.stream().anyMatch(known -> host.equals(known) || host.endsWith("." + known))) {
                return url;
            }
        } catch (IllegalArgumentException notAnAddress) {
            // Báo lỗi chung ở dưới.
        }
        throw AccountRules.badRequest("Đường dẫn video phải là liên kết TikTok, Facebook hoặc YouTube, bắt đầu bằng https://.");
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
