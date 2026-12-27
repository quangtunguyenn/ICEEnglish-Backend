package com.ice.iceenglish.modules.site;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Dọn dẹp mỗi đêm để database miễn phí (0,5 GB) không đầy và không giữ thông tin cá nhân lâu hơn cần thiết. */
@Slf4j
@Component
@RequiredArgsConstructor
public class MaintenanceJob {

    private static final String NOW = "(now() AT TIME ZONE 'Asia/Ho_Chi_Minh')";

    private final JdbcTemplate jdbc;

    @Scheduled(cron = "0 40 3 * * *", zone = "Asia/Ho_Chi_Minh")
    public void run() {
        try {
            // Phiên khách chỉ mở được trong 24 giờ nên sau 2 ngày không còn ai đọc đáp án chi tiết. Riêng bài của
            // bạn giữ chỗ được giữ 14 ngày, vì thầy cần xem câu nào nhiều bạn sai trước buổi chữa.
            int trimmed = jdbc.update("UPDATE guest_attempts SET answers = NULL, part_order = '[]', part_seconds = '{}', "
                    + "recommended_times = '{}' WHERE started_at < " + NOW + " - interval '2 days' AND part_order <> '[]' "
                    + "AND NOT EXISTS (SELECT 1 FROM campaign_seats s WHERE s.attempt_id = guest_attempts.id AND s.created_at > "
                    + NOW + " - interval '14 days')");
            int attempts = jdbc.update("DELETE FROM guest_attempts WHERE started_at < " + NOW + " - interval '180 days'");
            int links = jdbc.update("DELETE FROM account_links WHERE expires_at < " + NOW + " - interval '30 days'");
            int unpaid = jdbc.update("DELETE FROM enrollments WHERE status IN ('PENDING', 'CANCELLED') AND created_at < "
                    + NOW + " - interval '90 days'");
            jdbc.update("DELETE FROM campaign_seats WHERE created_at < " + NOW + " - interval '270 days'");
            jdbc.update("DELETE FROM daily_events WHERE day < current_date - 400");
            log.info("Dọn dẹp xong: rút gọn {} lượt khách, xóa {} lượt cũ, {} đường dẫn hết hạn, {} đơn bỏ dở.",
                    trimmed, attempts, links, unpaid);
        } catch (DataAccessException tomorrow) {
            log.warn("Chưa dọn dẹp được, tối mai thử lại: {}", tomorrow.getClass().getSimpleName());
        }
    }
}
