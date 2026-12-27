package com.ice.iceenglish.modules.guest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Lượt làm bài của khách. Lưu trong DB để không mất khi backend khởi động lại hoặc tự tắt lúc vắng người.
 * Kết quả không được lưu nguyên khối mà chấm lại từ {@link #answers}, nhờ vậy mỗi lượt chỉ tốn vài KB.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "guest_attempts", indexes = {
        @Index(name = "idx_guest_attempts_started", columnList = "started_at"),
        @Index(name = "idx_guest_attempts_exam", columnList = "exam_id, started_at")
})
public class GuestAttempt {

    /** Đồng thời là mã phiên mà trình duyệt gửi trong header X-Guest-Attempt. */
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "exam_id", nullable = false)
    private UUID examId;

    @Column(nullable = false, length = 20)
    private String mode;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Column(name = "total_questions", nullable = false)
    private Integer totalQuestions;

    @Column(name = "total_correct")
    private Integer totalCorrect;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "part_order", nullable = false, columnDefinition = "jsonb")
    private List<UUID> partOrder;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "part_seconds", nullable = false, columnDefinition = "jsonb")
    private Map<UUID, Integer> partSeconds;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recommended_times", nullable = false, columnDefinition = "jsonb")
    private Map<UUID, Integer> recommendedTimes;

    @Column(name = "active_part_id")
    private UUID activePartId;

    @Column(name = "active_part_started_at")
    private LocalDateTime activePartStartedAt;

    /** questionId -> A/B/C/D hoặc null nếu bỏ trống; chỉ có sau khi nộp. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<UUID, String> answers;
}
