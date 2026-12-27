package com.ice.iceenglish.modules.account;

import com.ice.iceenglish.core.security.RequestThrottle;
import com.ice.iceenglish.modules.account.AccountDtos.EmailRequest;
import com.ice.iceenglish.modules.account.AccountDtos.GoogleRequest;
import com.ice.iceenglish.modules.account.AccountDtos.LinkInfo;
import com.ice.iceenglish.modules.account.AccountDtos.LinkRequest;
import com.ice.iceenglish.modules.account.AccountDtos.PasswordRequest;
import com.ice.iceenglish.modules.account.AccountDtos.RegisterRequest;
import com.ice.iceenglish.modules.account.AccountDtos.Session;
import com.ice.iceenglish.modules.account.AccountDtos.UpdateRequest;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * {@code /auth/**} dưới đây mở cho người chưa đăng nhập nên đều có giới hạn số lượt;
 * {@code /account/**} cần đăng nhập, loại tài khoản nào cũng dùng được.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AccountController {

    // Cả lớp có thể cùng đăng ký qua một mạng wifi nên ngưỡng theo địa chỉ để rộng.
    private static final int SIGNUPS_PER_ADDRESS = 60;
    /** Mọi địa chỉ cộng lại: mỗi lượt đăng ký tốn khoảng một giây CPU của máy chủ miễn phí. */
    private static final int SIGNUPS_IN_TOTAL = 150;
    private static final int LINKS_PER_ADDRESS = 60;
    private static final int RESETS_PER_ADDRESS = 20;
    private static final int RESETS_PER_EMAIL = 3;
    private static final int PASSWORD_CHANGES_PER_ACCOUNT = 10;

    private final AccountService service;
    private final RequestThrottle throttle;

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Session register(@RequestBody RegisterRequest request, HttpServletRequest http) {
        limit("signup:" + RequestThrottle.clientAddress(http), SIGNUPS_PER_ADDRESS);
        limit("signup", SIGNUPS_IN_TOTAL);
        return service.register(request);
    }

    @PostMapping("/auth/google")
    public Session google(@RequestBody GoogleRequest request, HttpServletRequest http) {
        limit("google:" + RequestThrottle.clientAddress(http), SIGNUPS_PER_ADDRESS);
        return service.google(request.credential());
    }

    @PostMapping("/auth/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void forgotPassword(@RequestBody EmailRequest request, HttpServletRequest http) {
        String email = AccountRules.email(request.email());
        limit("reset:" + RequestThrottle.clientAddress(http), RESETS_PER_ADDRESS);
        limit("reset:" + email, RESETS_PER_EMAIL);
        service.forgotPassword(email);
    }

    @PostMapping("/auth/links/inspect")
    public LinkInfo inspectLink(@RequestBody LinkRequest request, HttpServletRequest http) {
        limit("link:" + RequestThrottle.clientAddress(http), LINKS_PER_ADDRESS);
        return service.inspectLink(request.token());
    }

    @PostMapping("/auth/links/use")
    public Session useLink(@RequestBody LinkRequest request, HttpServletRequest http) {
        limit("link:" + RequestThrottle.clientAddress(http), LINKS_PER_ADDRESS);
        return service.useLink(request.token(), request.username(), request.password());
    }

    @PostMapping("/auth/verify-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyEmail(@RequestBody LinkRequest request, HttpServletRequest http) {
        limit("link:" + RequestThrottle.clientAddress(http), LINKS_PER_ADDRESS);
        service.verifyEmail(request.token());
    }

    /** Người nhận bấm tắt thư ngay trong email, không cần đăng nhập. */
    @PostMapping("/auth/unsubscribe")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsubscribe(@RequestBody LinkRequest request, HttpServletRequest http) {
        limit("link:" + RequestThrottle.clientAddress(http), LINKS_PER_ADDRESS);
        service.unsubscribe(request.token());
    }

    @PatchMapping("/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@RequestBody UpdateRequest request, Authentication authentication) {
        service.update(authentication.getName(), request);
    }

    @PostMapping("/account/password")
    public Session changePassword(@RequestBody PasswordRequest request, Authentication authentication) {
        limit("password:" + authentication.getName(), PASSWORD_CHANGES_PER_ACCOUNT);
        return service.changePassword(authentication.getName(), request.currentPassword(), request.newPassword());
    }

    @PostMapping("/account/email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeEmail(@RequestBody EmailRequest request, Authentication authentication) {
        limit("verify:" + authentication.getName(), RESETS_PER_EMAIL);
        service.changeEmail(authentication.getName(), request.email(), request.password());
    }

    @PostMapping("/account/verification-email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resendVerification(Authentication authentication) {
        limit("verify:" + authentication.getName(), RESETS_PER_EMAIL);
        service.resendVerification(authentication.getName());
    }

    @DeleteMapping("/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication) {
        service.deleteOwn(authentication.getName());
    }

    private void limit(String key, int max) {
        if (!throttle.tryAcquire(key, max)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Bạn thử hơi nhiều lần, đợi khoảng 10 phút rồi làm lại nhé.");
        }
    }
}
