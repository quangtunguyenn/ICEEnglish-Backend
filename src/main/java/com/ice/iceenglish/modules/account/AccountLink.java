package com.ice.iceenglish.modules.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

/** Đường dẫn dùng một lần. Database chỉ giữ mã băm, mã thật chỉ nằm trong đường dẫn gửi cho người dùng. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "account_links", indexes = @Index(name = "idx_account_links_user", columnList = "user_id, purpose"))
public class AccountLink {

    public enum Purpose {
        /** Đặt lại mật khẩu cho tài khoản đã có. */
        RESET,
        /** Học viên mới tự chọn tên đăng nhập và mật khẩu. */
        ACTIVATE,
        VERIFY_EMAIL,
        /** Tạo một tài khoản quản trị mới. */
        ADMIN_SETUP
    }

    @Id
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Purpose purpose;

    @Column(name = "user_id")
    private UUID userId;

    /** Có giá trị khi đường dẫn được gửi qua email: mở được nghĩa là đúng chủ hộp thư. */
    @Column(length = 254)
    private String email;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "used_at")
    private LocalDateTime usedAt;
}
