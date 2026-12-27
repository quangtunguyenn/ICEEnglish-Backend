package com.ice.iceenglish.modules.enrollment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

import java.time.LocalDateTime;
import java.util.UUID;

/** Một lượt ghi danh ICE Masterclass, từ lúc giữ chỗ tới lúc nhận học phí. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "enrollments", indexes = @Index(name = "idx_enrollments_status", columnList = "status, created_at"))
public class Enrollment {

    public enum Status {
        /** Đã giữ chỗ, chưa chuyển khoản. */
        PENDING,
        /** Học sinh báo đã chuyển, chờ ICE đối chiếu. */
        CLAIMED,
        PAID,
        CANCELLED
    }

    /** Cũng là mã bí mật để người ghi danh xem lại đơn của mình. */
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** Nội dung chuyển khoản, ví dụ ICEK7M3QX. */
    @Column(nullable = false, unique = true, length = 16)
    private String code;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(nullable = false, length = 15)
    private String phone;

    @Column(length = 254)
    private String email;

    @Column(length = 500)
    private String note;

    /** Kênh đưa bạn ấy tới ICE: tiktok, facebook, zalo... */
    @Column(length = 40)
    private String source;

    @Column(nullable = false)
    private Integer amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "claimed_at")
    private LocalDateTime claimedAt;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "confirmed_by", length = 100)
    private String confirmedBy;

    @Column(name = "payment_ref", unique = true, length = 100)
    private String paymentRef;
}
