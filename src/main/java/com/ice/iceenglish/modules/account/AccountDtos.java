package com.ice.iceenglish.modules.account;

import java.time.LocalDateTime;
import java.util.UUID;

public final class AccountDtos {
    private AccountDtos() {
    }

    public record RegisterRequest(String fullName, String email, String password) {
    }

    public record GoogleRequest(String credential) {
    }

    public record EmailRequest(String email, String password) {
    }

    public record LinkRequest(String token, String username, String password) {
    }

    public record UpdateRequest(String fullName, String phone, Boolean weeklyEmail, String avatar) {
    }

    public record PasswordRequest(String currentPassword, String newPassword) {
    }

    /** {@code created} để trang chào mừng người mới khác với người quay lại. */
    public record Session(String token, String role, boolean created) {
    }

    /** Những gì trang kích hoạt cần để hiện đúng biểu mẫu. */
    public record LinkInfo(String purpose, String fullName, String suggestedUsername, int minPasswordLength,
            LocalDateTime expiresAt) {
    }

    public record InviteRequest(String fullName, String phone, String email, String role) {
    }

    public record RoleRequest(String role) {
    }

    /** Mã đường dẫn một lần; chỉ trả về lúc cấp, không xem lại được. */
    public record IssuedLink(UUID accountId, String purpose, String token, LocalDateTime expiresAt) {
    }

    /** Một dòng trong danh sách tài khoản, kèm kết quả tự học để người tư vấn biết nên gọi ai trước. */
    public record AccountRow(UUID id, String role, String fullName, String username, String email, boolean emailVerified,
            String phone, boolean active, boolean activated, LocalDateTime createdAt, LocalDateTime lastSeenAt,
            int examCount, Double bestScore, Double lastScore, Double targetScore, int savedWords) {
    }
}
