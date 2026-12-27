package com.ice.iceenglish.modules.users.service;

import com.ice.iceenglish.core.security.JwtService;
import com.ice.iceenglish.core.time.ServerTime;
import com.ice.iceenglish.modules.account.AccountRules;
import com.ice.iceenglish.modules.users.dto.LoginRequest;
import com.ice.iceenglish.modules.users.dto.StudentCreateRequest;
import com.ice.iceenglish.modules.users.dto.UserProfileResponse;
import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final String WRONG_CREDENTIALS = "Tên đăng nhập hoặc mật khẩu không chính xác.";
    private static final Set<String> LOGIN_ROLES = Set.of("MEMBER", "STUDENT", "TEACHER", "ADMIN");
    private static final Duration SEEN_INTERVAL = Duration.ofHours(1);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService; // Inject JwtService đã tạo
    private final LoginProtection loginProtection;

    public User createStudent(StudentCreateRequest request) {
        if (userRepository.existsByUsername(request.getUsername())) {
            throw new RuntimeException("Tài khoản đã tồn tại!");
        }

        User student = User.builder()
                .username(request.getUsername())
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .fullName(request.getFullName())
                .studentIrn(request.getStudentIrn())
                .passwordMock(request.getPasswordMock())
                .dob(request.getDob())
                .gender(request.getGender())
                .role("STUDENT")
                .build();

        return userRepository.save(student);
    }

    public String login(LoginRequest request) {
        String typed = request.getUsername() == null ? "" : request.getUsername().trim();
        loginProtection.assertNotLocked(typed);
        User user = findForLogin(typed)
                .orElseThrow(() -> {
                    loginProtection.recordFailure(typed);
                    return new ResponseStatusException(HttpStatus.UNAUTHORIZED, WRONG_CREDENTIALS);
                });
        // Đếm theo tài khoản, để đổi qua lại giữa tên đăng nhập và email không được thêm lượt thử.
        loginProtection.assertNotLocked(user.getUsername());

        if (!loginProtection.verify(() -> user.getPasswordHash() != null
                && passwordEncoder.matches(request.getPassword(), user.getPasswordHash()))) {
            loginProtection.recordFailure(user.getUsername());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, WRONG_CREDENTIALS);
        }
        if (!Boolean.TRUE.equals(user.getIsActive())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tài khoản đã bị vô hiệu hóa.");
        }
        String role = user.getRole() == null ? "" : user.getRole().trim().toUpperCase(Locale.ROOT);
        if (!LOGIN_ROLES.contains(role)) {
            throw new IllegalStateException("Role người dùng không hợp lệ.");
        }
        String token = jwtService.generateToken(user.getUsername(), role, user.getId());
        loginProtection.clearFailures(user.getUsername());
        return token;
    }

    /** Nhận tên đăng nhập, email hoặc số điện thoại, không bắt gõ đúng chữ hoa chữ thường. */
    private Optional<User> findForLogin(String typed) {
        String lower = typed.toLowerCase(Locale.ROOT);
        if (lower.contains("@")) {
            // Email đi trước: tài khoản cũ có thể đang dùng email của người khác làm tên đăng nhập.
            return userRepository.findByEmail(lower).or(() -> userRepository.findByUsername(typed));
        }
        Optional<User> exact = userRepository.findByUsername(typed);
        if (exact.isPresent()) {
            return exact;
        }
        String phone = AccountRules.phoneOrNull(typed);
        String candidate = phone == null ? lower : phone;
        return candidate.equals(typed) ? Optional.empty() : userRepository.findByUsername(candidate);
    }

    public UserProfileResponse getProfile(String username, List<String> authorities) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalStateException("Không tìm thấy tài khoản đăng nhập."));
        LocalDateTime now = LocalDateTime.now(ServerTime.CLOCK);
        if (user.getLastSeenAt() == null || user.getLastSeenAt().isBefore(now.minus(SEEN_INTERVAL))) {
            userRepository.touch(user.getId(), now);
        }
        return UserProfileResponse.builder()
                .id(user.getId())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .studentIrn(user.getStudentIrn())
                .passwordMock(user.getPasswordMock())
                .dob(user.getDob())
                .gender(user.getGender())
                .isActive(user.getIsActive())
                .role(user.getRole())
                .email(user.getEmail())
                .emailVerified(user.getEmailVerified())
                .phone(user.getPhone())
                .weeklyEmail(user.getWeeklyEmail())
                .avatar(user.getAvatar())
                .hasPassword(user.getPasswordHash() != null)
                .hasGoogle(user.getGoogleSub() != null)
                .reportToken(user.getReportToken())
                .authorities(authorities)
                .build();
    }
}