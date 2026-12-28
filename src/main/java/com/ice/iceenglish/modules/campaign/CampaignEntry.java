package com.ice.iceenglish.modules.campaign;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Một lượt làm bài của một tập. Không có tên, số điện thoại hay địa chỉ mạng; {@code participant} chỉ là mã băm để
 * mỗi máy tính một lượt mỗi tập. Đọc và ghi qua {@link CampaignService}.
 */
@Getter
@NoArgsConstructor
@Entity
@Table(name = "campaign_entries")
@IdClass(CampaignEntry.Key.class)
public class CampaignEntry {

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private Integer week;
        private String participant;
    }

    @Id
    private Integer week;

    @Id
    @Column(length = 64)
    private String participant;

    @Column(nullable = false, length = 80)
    private String school;

    /** Tên trường học sinh tự gõ khi chọn "Trường khác"; chỉ quản trị viên thấy. */
    @Column(name = "other_school", length = 80)
    private String otherSchool;

    @Column(name = "takes_exam", length = 5)
    private String takesExam;

    @Column(nullable = false, length = 40)
    private String answers;

    @Column(nullable = false)
    private Integer answered;

    @Column(nullable = false)
    private Integer correct;

    @Column(nullable = false)
    private Integer seconds;

    @Column(name = "class_code", length = 12)
    private String classCode;

    @Column(name = "teacher_question", length = 200)
    private String teacherQuestion;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
