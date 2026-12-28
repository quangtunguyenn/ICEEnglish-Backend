package com.ice.iceenglish.modules.study;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ice.iceenglish.core.mail.Mail;
import com.ice.iceenglish.core.mail.Mailer;
import com.ice.iceenglish.modules.account.UnsubscribeTokens;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Tối Chủ nhật gửi tổng kết tuần cho những bạn đã bật thư tuần và đã xác nhận email. */
@Slf4j
@Component
public class WeeklyEmailJob {

    record Week(int exams, double lastScore, int activeDays, int dueWords) {
        boolean isEmpty() {
            return exams == 0 && activeDays == 0 && dueWords == 0;
        }
    }

    private record Recipient(UUID id, String email, String fullName, String progress, String words) {
    }

    private static final int MAX_RECIPIENTS = 55;
    private static final String ELIGIBLE =
            "WHERE u.weekly_email AND u.email_verified AND u.is_active AND u.role IN ('MEMBER', 'STUDENT')";
    private static final long DAY_MILLIS = 86_400_000L;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Mailer mailer;
    private final UnsubscribeTokens unsubscribe;
    private final Clock serverClock;
    private final String siteUrl;

    public WeeklyEmailJob(JdbcTemplate jdbc, ObjectMapper mapper, Mailer mailer, UnsubscribeTokens unsubscribe,
            Clock serverClock, @Value("${app.site-url:https://iceenglish.vn}") String siteUrl) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.mailer = mailer;
        this.unsubscribe = unsubscribe;
        this.serverClock = serverClock;
        this.siteUrl = siteUrl;
    }

    @Scheduled(cron = "0 30 18 * * SUN", zone = "Asia/Ho_Chi_Minh")
    public void run() {
        if (!mailer.isEnabled()) {
            return;
        }
        int sent = 0;
        List<Recipient> recipients = recipients();
        Integer eligible = jdbc.queryForObject("SELECT count(*) FROM users u " + ELIGIBLE, Integer.class);
        if (eligible != null && eligible > recipients.size()) {
            log.warn("Có {} bạn nhận thư tuần nhưng gói email miễn phí chỉ đủ {} thư, các bạn còn lại được luân phiên tuần sau.",
                    eligible, recipients.size());
        }
        for (Recipient recipient : recipients) {
            Week week = summarize(recipient.progress(), recipient.words());
            if (!week.isEmpty() && mailer.send(recipient.email(), mail(recipient, week), Mailer.Priority.REMINDER)) {
                sent++;
            }
        }
        log.info("Đã gửi {} thư tổng kết tuần.", sent);
    }

    private List<Recipient> recipients() {
        return jdbc.query("""
                SELECT u.id, u.email, u.full_name, p.data::text AS progress, w.data::text AS words
                FROM users u
                LEFT JOIN study_docs p ON p.user_id = u.id AND p.kind = 'progress'
                LEFT JOIN study_docs w ON w.user_id = u.id AND w.kind = 'words'
                """ + ELIGIBLE + " ORDER BY md5(u.id::text || ?) LIMIT ?",
                (row, index) -> new Recipient(row.getObject("id", UUID.class), row.getString("email"),
                        row.getString("full_name"), row.getString("progress"), row.getString("words")),
                // Thứ tự đổi theo tuần, nên khi đông hơn hạn mức thì không phải lúc nào cũng cùng một nhóm nhận thư.
                LocalDate.now(serverClock).toString(), MAX_RECIPIENTS);
    }

    Week summarize(String progressJson, String wordsJson) {
        JsonNode progress = read(progressJson);
        LocalDate today = LocalDate.now(serverClock);
        long weekAgo = serverClock.millis() - 7 * DAY_MILLIS;
        int exams = 0;
        long latest = 0;
        double lastScore = 0;
        for (JsonNode attempt : progress.path("history")) {
            long at = attempt.path("at").asLong();
            if (at >= weekAgo) {
                exams++;
            }
            if (at > latest) {
                latest = at;
                lastScore = attempt.path("score").asDouble();
            }
        }
        int activeDays = 0;
        for (int back = 0; back < 7; back++) {
            if (progress.path("days").has(today.minusDays(back).toString())) {
                activeDays++;
            }
        }
        int dueWords = 0;
        for (JsonNode word : read(wordsJson).path("items")) {
            if (!word.has("del") && word.path("due").asLong(Long.MAX_VALUE) <= today.toEpochDay()) {
                dueWords++;
            }
        }
        return new Week(exams, lastScore, activeDays, dueWords);
    }

    private Mail mail(Recipient recipient, Week week) {
        List<String> facts = new ArrayList<>();
        facts.add(week.exams() == 0 ? "Tuần này bạn chưa làm đề nào." : "Bạn đã làm " + week.exams() + " đề, điểm gần nhất "
                + (week.lastScore() + "").replace('.', ',').replaceAll(",0$", "") + ".");
        facts.add("Bạn học " + week.activeDays() + " trên 7 ngày.");
        if (week.dueWords() > 0) {
            facts.add(week.dueWords() + " từ đang tới hạn ôn. Ôn đúng lúc sắp quên thì nhớ lâu nhất.");
        }
        return Mail.about("Tuần học tiếng Anh của bạn").title("Chào " + recipient.fullName() + "!")
                .paragraph("Tổng kết tuần này ở ICE English:").list(facts)
                .button(week.dueWords() > 0 ? "Ôn 5 phút ngay" : "Làm một đề", siteUrl + (week.dueWords() > 0 ? "/on-tap" : "/luyen-de"))
                .unsubscribe(siteUrl + "/tat-thu#" + unsubscribe.create(recipient.id())).build();
    }

    private JsonNode read(String json) {
        try {
            return json == null ? mapper.createObjectNode() : mapper.readTree(json);
        } catch (JsonProcessingException damaged) {
            return mapper.createObjectNode();
        }
    }
}
