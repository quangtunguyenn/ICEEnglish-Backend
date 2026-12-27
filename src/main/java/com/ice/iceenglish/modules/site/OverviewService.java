package com.ice.iceenglish.modules.site;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Số liệu để người điều hành biết khách rơi ở bước nào và hôm nay cần làm gì. */
@Service
@RequiredArgsConstructor
public class OverviewService {

    public record Day(LocalDate day, long visits, long exams, long signups, long leads) {
    }

    /** {@code previous} là khoảng thời gian liền trước, cùng độ dài, để so sánh. */
    public record Overview(int days, Map<String, Long> events, Map<String, Long> previous, List<Day> daily,
            long members, long students, long newLeads, long openEnrollments, long activeThisWeek) {
    }

    private final JdbcTemplate jdbc;
    private final Clock serverClock;

    @Transactional(readOnly = true)
    public Overview overview(int requestedDays) {
        int days = Math.max(1, Math.min(90, requestedDays));
        LocalDate today = LocalDate.now(serverClock);
        LocalDate from = today.minusDays(days - 1L);
        return new Overview(days, totals(from, today), totals(from.minusDays(days), from.minusDays(1)), daily(from, today),
                count("SELECT count(*) FROM users WHERE role = 'MEMBER'"),
                count("SELECT count(*) FROM users WHERE role = 'STUDENT'"),
                count("SELECT count(*) FROM consultation_requests WHERE status = 'NOT_DONE'"),
                count("SELECT count(*) FROM enrollments WHERE status IN ('PENDING', 'CLAIMED')"),
                count("SELECT count(*) FROM users WHERE role IN ('MEMBER', 'STUDENT') "
                        + "AND last_seen_at >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh') - interval '7 days'"));
    }

    private Map<String, Long> totals(LocalDate from, LocalDate to) {
        Map<String, Long> totals = new LinkedHashMap<>();
        jdbc.query("SELECT name, sum(total) AS total FROM daily_events WHERE day BETWEEN ? AND ? GROUP BY name ORDER BY name",
                row -> { totals.put(row.getString("name"), row.getLong("total")); }, Date.valueOf(from), Date.valueOf(to));
        return totals;
    }

    private List<Day> daily(LocalDate from, LocalDate to) {
        return jdbc.query("""
                SELECT d.day::date AS day,
                       COALESCE(sum(e.total) FILTER (WHERE e.name = 'visit'), 0) AS visits,
                       COALESCE(sum(e.total) FILTER (WHERE e.name = 'exam_submitted'), 0) AS exams,
                       COALESCE(sum(e.total) FILTER (WHERE e.name = 'signup'), 0) AS signups,
                       COALESCE(sum(e.total) FILTER (WHERE e.name = 'lead'), 0) AS leads
                FROM generate_series(?::date, ?::date, interval '1 day') AS d(day)
                LEFT JOIN daily_events e ON e.day = d.day::date
                GROUP BY d.day ORDER BY d.day""",
                (row, index) -> new Day(row.getObject("day", LocalDate.class), row.getLong("visits"), row.getLong("exams"),
                        row.getLong("signups"), row.getLong("leads")), Date.valueOf(from), Date.valueOf(to));
    }

    private long count(String sql) {
        Long value = jdbc.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }
}
