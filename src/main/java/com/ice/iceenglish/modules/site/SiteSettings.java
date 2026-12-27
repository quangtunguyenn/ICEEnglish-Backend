package com.ice.iceenglish.modules.site;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/** Một dòng duy nhất, chứa những gì quản trị viên điền trong mục Cài đặt. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "site_settings")
public class SiteSettings {

    public static final int ID = 1;

    @Id
    private Integer id = ID;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String data;

    @Column(name = "teacher_photo", columnDefinition = "bytea")
    private byte[] teacherPhoto;

    /** Ảnh ở kho Cloudinary. Có đường dẫn này thì teacherPhoto trống. */
    @Column(name = "teacher_photo_url", length = 500)
    private String teacherPhotoUrl;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "updated_by", length = 100)
    private String updatedBy;
}
