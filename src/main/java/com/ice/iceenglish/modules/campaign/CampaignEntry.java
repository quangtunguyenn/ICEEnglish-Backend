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
 * Một lượt giải câu của tuần. Không có tên, số điện thoại hay địa chỉ mạng; {@code participant} chỉ là mã băm để
 * mỗi máy tính một lượt mỗi tuần. Đọc và ghi qua {@link CampaignService}.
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

    @Column(nullable = false, length = 1)
    private String choice;

    @Column(nullable = false)
    private boolean correct;

    /** Tình huống học sinh góp cho tập sau; chỉ quản trị viên thấy. */
    @Column(length = 200)
    private String idea;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
