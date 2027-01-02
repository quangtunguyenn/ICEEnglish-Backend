package com.ice.iceenglish.modules.site;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Đếm các bước từ lúc vào trang tới lúc ghi danh. Cộng dồn trong bộ nhớ rồi mới ghi, để lượt xem trang không làm
 * database miễn phí phải thức liên tục.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EventCounter {

    /** Những bước trình duyệt được phép báo. Tên lạ bị bỏ qua. */
    static final Set<String> FROM_BROWSER = Set.of(
            "visit", "mini_test_started", "mini_test_finished", "exam_started", "exam_submitted", "words_saved",
            "review_done", "roadmap_made", "chat_opened", "chat_asked", "ai_explained", "course_viewed",
            "enroll_viewed", "parent_share", "report_viewed", "phone_tapped",
            "reading_started", "reading_done", "traps_done", "stage_done",
            "week_started", "class_visited", "score_shared", "parents_sent", "slip_viewed", "seat_viewed", "join_tapped",
            "from_tiktok", "from_facebook", "from_zalo", "from_google", "from_friend");

    private record Key(LocalDate day, String name) {
    }

    private final JdbcTemplate jdbc;
    private final Clock serverClock;
    private final Map<Key, AtomicLong> pending = new ConcurrentHashMap<>();

    public void count(String name) {
        pending.computeIfAbsent(new Key(LocalDate.now(serverClock), name), key -> new AtomicLong()).incrementAndGet();
    }

    void countFromBrowser(String name) {
        if (FROM_BROWSER.contains(name)) {
            count(name);
        }
    }

    @Scheduled(initialDelay = 300_000, fixedDelay = 300_000)
    @PreDestroy
    public synchronized void flush() {
        for (Key key : Set.copyOf(pending.keySet())) {
            AtomicLong counter = pending.get(key);
            long amount = counter.getAndSet(0);
            if (amount == 0) {
                // Giữ lại bộ đếm của hôm nay, chỉ dọn ngày đã qua.
                if (key.day().isBefore(LocalDate.now(serverClock))) {
                    pending.remove(key);
                }
                continue;
            }
            try {
                jdbc.update("""
                        INSERT INTO daily_events (day, name, total) VALUES (?, ?, ?)
                        ON CONFLICT (day, name) DO UPDATE SET total = daily_events.total + EXCLUDED.total""",
                        Date.valueOf(key.day()), key.name(), amount);
            } catch (DataAccessException later) {
                counter.addAndGet(amount);
                log.warn("Chưa ghi được số lượt trong ngày: {}", later.getClass().getSimpleName());
                return;
            }
        }
    }
}
