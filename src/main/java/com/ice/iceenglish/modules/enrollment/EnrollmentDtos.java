package com.ice.iceenglish.modules.enrollment;

import com.ice.iceenglish.modules.account.AccountDtos.IssuedLink;
import com.ice.iceenglish.modules.enrollment.Enrollment.Status;

import java.time.LocalDateTime;
import java.util.UUID;

public final class EnrollmentDtos {
    private EnrollmentDtos() {
    }

    public record CreateRequest(String fullName, String phone, String email, String note, String source) {
    }

    /** Bản cho người ghi danh. {@code needsActivation}: đã nhận học phí nhưng tài khoản chưa có mật khẩu. */
    public record Receipt(UUID id, String code, String fullName, int amount, Status status, LocalDateTime createdAt,
            boolean needsActivation) {
    }

    public record Row(UUID id, String code, UUID userId, String fullName, String phone, String email, String note, String source,
            int amount, Status status, LocalDateTime createdAt, LocalDateTime claimedAt, LocalDateTime paidAt, String confirmedBy,
            String paymentRef) {
        static Row from(Enrollment e) {
            return new Row(e.getId(), e.getCode(), e.getUserId(), e.getFullName(), e.getPhone(), e.getEmail(), e.getNote(),
                    e.getSource(), e.getAmount(), e.getStatus(), e.getCreatedAt(), e.getClaimedAt(), e.getPaidAt(), e.getConfirmedBy(),
                    e.getPaymentRef());
        }
    }

    /**
     * {@code link} trống khi người ghi danh đã có tài khoản và mật khẩu. {@code separateAccount}: email ghi danh đã thuộc
     * về một tài khoản miễn phí, nên học viên có thêm tài khoản riêng.
     */
    public record Confirmation(Row enrollment, IssuedLink link, boolean separateAccount) {
    }
}
