package com.ice.iceenglish.modules.users.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@DynamicUpdate // Chỉ ghi cột vừa đổi, để hai việc chạy cùng lúc trên một tài khoản không ghi đè lên nhau.
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true, length = 100)
    private String username;

    /** Trống khi tài khoản chỉ đăng nhập bằng Google hoặc chưa kích hoạt. */
    @Column(name = "password_hash")
    @JsonIgnore
    private String passwordHash;

    @Column(nullable = false, length = 20)
    private String role; // 'MEMBER' (miễn phí), 'STUDENT', 'TEACHER', 'ADMIN'

    @Column(name = "full_name", length = 150)
    private String fullName;

    @Column(name = "student_irn", length = 50)
    private String studentIrn;

    @Column(name = "password_mock", length = 100)
    private String passwordMock;

    @Column(name = "dob")
    private LocalDate dob;

    @Column(length = 20)
    private String gender;

    /** Luôn lưu chữ thường. */
    @Column(length = 254, unique = true)
    private String email;

    @Builder.Default
    @Column(name = "email_verified", nullable = false)
    private Boolean emailVerified = false;

    @JsonIgnore
    @Column(name = "google_sub", length = 64, unique = true)
    private String googleSub;

    @Column(length = 15)
    private String phone;

    /** Đồng ý nhận email tổng kết mỗi tuần. */
    @Builder.Default
    @Column(name = "weekly_email", nullable = false)
    private Boolean weeklyEmail = false;

    /** Nhân vật chọn làm ảnh đại diện; trống thì hiện chữ cái đầu của tên. */
    @Column(length = 10)
    private String avatar;

    /** Mã trong đường dẫn báo cáo gửi ba mẹ; trống là chưa mở báo cáo. */
    @JsonIgnore
    @Column(name = "report_token", unique = true)
    private UUID reportToken;

    /** Phiên đăng nhập cấp trước thời điểm này không còn dùng được (vừa đổi mật khẩu). */
    @JsonIgnore
    @Column(name = "sessions_valid_from")
    private LocalDateTime sessionsValidFrom;

    @Column(name = "last_seen_at")
    private LocalDateTime lastSeenAt;

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
