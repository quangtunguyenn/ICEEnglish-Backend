package com.ice.iceenglish.modules.campaign;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Một tuần của chuỗi "Giả sử": tình huống trong video và câu hỏi học sinh giải trên website. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "campaign_rounds")
public class CampaignRound {

    /** Tính lượt cho trường từ ngày mở tới hết ngày thứ sáu sau đó (thứ Hai tới thứ Bảy), Chủ nhật công bố. */
    private static final int COUNTING_DAYS = 5;

    @Id
    private Integer week;

    @Column(name = "opens_on", nullable = false)
    private LocalDate opensOn;

    @Column(nullable = false, length = 160)
    private String situation;

    @Column(length = 120)
    private String topic;

    @Column(length = 2000)
    private String question;

    @Column(name = "option_a", length = 400)
    private String optionA;

    @Column(name = "option_b", length = 400)
    private String optionB;

    @Column(name = "option_c", length = 400)
    private String optionC;

    @Column(name = "option_d", length = 400)
    private String optionD;

    @Column(length = 1)
    private String answer;

    @Column(length = 2000)
    private String explanation;

    @Column(name = "video_url", length = 300)
    private String videoUrl;

    /** Câu lấy từ bộ đề ACA thì trang mới gọi là "câu ACA". */
    @Column(name = "from_aca", nullable = false)
    private boolean fromAca;

    @Column(nullable = false)
    private boolean published;

    /** Trường lên sóng, do ICE công bố. */
    @Column(length = 80)
    private String winner;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public LocalDate countsUntil() {
        return opensOn.plusDays(COUNTING_DAYS);
    }

    boolean isCounting(LocalDate today) {
        return published && !today.isBefore(opensOn) && !today.isAfter(countsUntil());
    }

    boolean isComplete() {
        return question != null && optionA != null && optionB != null && optionC != null && optionD != null
                && answer != null && explanation != null;
    }
}
