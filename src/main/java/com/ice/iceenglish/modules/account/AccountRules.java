package com.ice.iceenglish.modules.account;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Kiểm tra và chuẩn hóa thông tin tài khoản; thông báo lỗi viết cho học sinh đọc. */
public final class AccountRules {

    public static final int LEARNER_PASSWORD = 8;
    public static final int STAFF_PASSWORD = 10;

    /** BCrypt chỉ băm 72 byte đầu, dài hơn thì phần sau không có tác dụng. */
    private static final int MAX_PASSWORD_BYTES = 72;
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{M}]+(?:[ .'’-]+[\\p{L}\\p{M}]+)*\\.?");
    private static final Pattern EMAIL = Pattern.compile("[a-z0-9._%+-]{1,64}@[a-z0-9-]+(?:\\.[a-z0-9-]+)+");
    /** Không cho dấu @, để không ai lấy email của người khác làm tên đăng nhập. */
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9._+-]{2,49}");
    /** Đầu số di động đang dùng ở Việt Nam: 03, 05, 07, 08, 09. */
    private static final Pattern MOBILE = Pattern.compile("0[35789]\\d{8}");
    private static final Pattern LANDLINE = Pattern.compile("02\\d{8,9}");

    /** Khớp với danh sách nhân vật ở giao diện (components/account/Avatar.jsx). */
    private static final Set<String> AVATARS = Set.of("ice", "huy", "mai", "tri", "binh", "vy");

    private static final String PHONE_HELP = "Số điện thoại chưa đúng, ví dụ 0901 234 567.";

    private AccountRules() {
    }

    public static String avatar(String id) {
        if (!AVATARS.contains(id)) {
            throw badRequest("Chưa có ảnh đại diện này, bạn chọn lại nhé.");
        }
        return id;
    }

    public static String fullName(String raw) {
        String name = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (name.length() < 2 || name.length() > 100 || !NAME.matcher(name).matches()) {
            throw badRequest("Nhập họ tên bằng chữ, từ 2 chữ cái trở lên.");
        }
        return name;
    }

    public static String email(String raw) {
        String email = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (email.length() > 100 || !EMAIL.matcher(email).matches()) {
            throw badRequest("Email chưa đúng, ví dụ ten@gmail.com.");
        }
        return email;
    }

    public static String emailOrNull(String raw) {
        return raw == null || raw.isBlank() ? null : email(raw);
    }

    public static String username(String raw) {
        String username = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(username).matches()) {
            throw badRequest("Tên đăng nhập dài 3 đến 50 ký tự, chỉ gồm chữ không dấu, số và các dấu . _ -");
        }
        return username;
    }

    public static void password(String password, int minLength) {
        if (password == null || password.length() < minLength) {
            throw badRequest("Mật khẩu cần ít nhất " + minLength + " ký tự.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw badRequest("Mật khẩu dài quá, dùng tối đa khoảng 60 ký tự thôi.");
        }
    }

    public static String phone(String raw) {
        String phone = phoneOrNull(raw);
        if (phone == null) {
            throw badRequest(PHONE_HELP);
        }
        return phone;
    }

    /** Số để ICE gọi lại, nhận cả số bàn của gia đình. */
    public static String callablePhone(String raw) {
        String digits = digits(raw);
        if (!MOBILE.matcher(digits).matches() && !LANDLINE.matcher(digits).matches()) {
            throw badRequest(PHONE_HELP);
        }
        return digits;
    }

    /** "+84 901.234.567" -> "0901234567"; trả null nếu không phải số di động Việt Nam. */
    public static String phoneOrNull(String raw) {
        String digits = digits(raw);
        return MOBILE.matcher(digits).matches() ? digits : null;
    }

    /** Nhận cả cách gõ thừa số 0 sau mã nước: "+84 0901 234 567". */
    private static String digits(String raw) {
        return raw == null ? "" : raw.trim().replaceAll("[\\s.()-]", "").replaceFirst("^(?:\\+840?|84(?=\\d{9}$))", "0");
    }

    /** Cắt bớt ghi chú tự do, trả null nếu trống. */
    public static String note(String raw, int maxLength) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String note = raw.trim();
        return note.length() <= maxLength ? note : note.substring(0, maxLength);
    }

    public static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
