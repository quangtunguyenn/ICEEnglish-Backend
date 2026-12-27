package com.ice.iceenglish.modules.study;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Dữ liệu tự học của một tài khoản: {@code words} (từ đã lưu), {@code mistakes} (sổ câu sai), {@code progress}
 * (lịch sử điểm, chuỗi ngày, mục tiêu). Máy chủ chỉ cất nguyên khối JSON; trình duyệt lo phần gộp.
 * Đọc ghi qua {@link StudyService} bằng SQL; lớp này chỉ mô tả bảng.
 */
@Getter
@NoArgsConstructor
@Entity
@Table(name = "study_docs")
@IdClass(StudyDoc.Key.class)
public class StudyDoc {

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private UUID userId;
        private String kind;
    }

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Id
    @Column(length = 20)
    private String kind;

    @Column(nullable = false)
    private Integer version;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String data;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
