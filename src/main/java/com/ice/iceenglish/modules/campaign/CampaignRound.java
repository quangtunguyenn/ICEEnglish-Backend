package com.ice.iceenglish.modules.campaign;

import com.ice.iceenglish.modules.campaign.CampaignDtos.Content;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;

/** Một tập của chuỗi "Giả sử": tình huống trong video và bài học sinh làm trên website. {@code week} là số tập. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "campaign_rounds")
public class CampaignRound {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Nút nổi bật ở trang kết quả: thi trọn đề, gặp thầy, rủ trường (CLASS), gửi ba mẹ, vào lớp. */
    public enum Button { EXAM, TEACHER, CLASS, PARENTS, JOIN }

    @Id
    private Integer week;

    @Column(name = "opens_on", nullable = false)
    private LocalDate opensOn;

    /** Giờ khóa sổ đua trường, mỗi tập tự đặt. Bài vẫn mở để làm bù sau giờ này. */
    @Column(name = "closes_at", nullable = false)
    private LocalDateTime closesAt;

    @Column(nullable = false, length = 160)
    private String title;

    @Column(length = 120)
    private String topic;

    /** Tên đề và nguồn, ví dụ "Đề ACA số 1" hoặc tên trường, Sở và năm. */
    @Column(length = 160)
    private String source;

    @Column(nullable = false)
    private Integer minutes;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "question_count", nullable = false)
    private Integer questionCount;

    @Column(name = "invite_line", length = 240)
    private String inviteLine;

    @Column(name = "main_button", nullable = false, length = 10)
    private String mainButton;

    /** Buổi chữa chung; trống là tập đó không có buổi chữa. */
    @Column(name = "session_at")
    private LocalDateTime sessionAt;

    @Column(name = "session_url", length = 500)
    private String sessionUrl;

    @Column(name = "exam_id")
    private UUID examId;

    @Column(name = "video_url", length = 300)
    private String videoUrl;

    @Column(nullable = false)
    private boolean published;

    /** Trường ICE tự chọn, ví dụ khi hai trường bằng nhau. Trống thì lấy trường đông nhất lúc khóa sổ. */
    @Column(length = 80)
    private String winner;

    @Column(name = "video_views")
    private Integer videoViews;

    @Column(name = "fix_note", length = 300)
    private String fixNote;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Giờ khóa sổ khi chưa ai đặt: 18:00 Chủ nhật kế tiếp. */
    static LocalDateTime defaultClosing(LocalDate opensOn) {
        return opensOn.with(TemporalAdjusters.next(DayOfWeek.SUNDAY)).atTime(18, 0);
    }

    boolean isCounting(LocalDateTime now) {
        return published && !now.toLocalDate().isBefore(opensOn) && now.isBefore(closesAt);
    }

    Content readContent() {
        try {
            return JSON.readValue(content, Content.class);
        } catch (JsonProcessingException broken) {
            throw new IllegalStateException("Nội dung tuần " + week + " không đọc được", broken);
        }
    }

    void writeContent(Content value) {
        try {
            content = JSON.writeValueAsString(value);
            questionCount = value.questions().size();
        } catch (JsonProcessingException broken) {
            throw new IllegalStateException(broken);
        }
    }
}
