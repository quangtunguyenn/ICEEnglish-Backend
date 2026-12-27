package com.ice.iceenglish.modules.enrollment;

import com.ice.iceenglish.core.security.RequestThrottle;
import com.ice.iceenglish.modules.account.AccountDtos.IssuedLink;
import com.ice.iceenglish.modules.enrollment.EnrollmentDtos.Confirmation;
import com.ice.iceenglish.modules.enrollment.EnrollmentDtos.CreateRequest;
import com.ice.iceenglish.modules.enrollment.EnrollmentDtos.Receipt;
import com.ice.iceenglish.modules.enrollment.EnrollmentDtos.Row;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class EnrollmentController {

    private static final int CREATED_PER_ADDRESS = 20;
    /** Mọi địa chỉ cộng lại, vì người phá có thể đổi địa chỉ liên tục. */
    private static final int CREATED_IN_TOTAL = 100;
    private static final int READS_PER_ADDRESS = 400;

    private final EnrollmentService service;
    private final RequestThrottle throttle;

    /** Mở cho mọi người; có đăng nhập thì đơn gắn luôn với tài khoản đó. */
    @PostMapping("/enrollments")
    @ResponseStatus(HttpStatus.CREATED)
    public Receipt create(@RequestBody CreateRequest request, Authentication authentication, HttpServletRequest http) {
        limit("enroll:" + RequestThrottle.clientAddress(http), CREATED_PER_ADDRESS);
        limit("enroll", CREATED_IN_TOTAL);
        return service.create(request, authentication == null ? null : authentication.getName());
    }

    @GetMapping("/enrollments/{id}")
    public Receipt find(@PathVariable UUID id, HttpServletRequest http) {
        limit("enroll-read:" + RequestThrottle.clientAddress(http), READS_PER_ADDRESS);
        return service.find(id);
    }

    @PostMapping("/enrollments/{id}/claim")
    public Receipt claim(@PathVariable UUID id, HttpServletRequest http) {
        limit("enroll:" + RequestThrottle.clientAddress(http), CREATED_PER_ADDRESS);
        return service.claim(id);
    }

    @PostMapping("/enrollments/{id}/activation")
    public IssuedLink activation(@PathVariable UUID id, HttpServletRequest http) {
        limit("enroll:" + RequestThrottle.clientAddress(http), CREATED_PER_ADDRESS);
        return service.activation(id);
    }

    @GetMapping("/admin/enrollments")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    public List<Row> list() {
        return service.list();
    }

    @PostMapping("/admin/enrollments/{id}/confirm")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    public Confirmation confirm(@PathVariable UUID id, Authentication authentication) {
        return service.confirm(id, authentication.getName(), null);
    }

    @PostMapping("/admin/enrollments/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    public Row cancel(@PathVariable UUID id) {
        return service.cancel(id);
    }

    private void limit(String key, int max) {
        if (!throttle.tryAcquire(key, max)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Bạn thử hơi nhiều lần, đợi khoảng 10 phút hoặc gọi thẳng cho ICE nhé.");
        }
    }
}
