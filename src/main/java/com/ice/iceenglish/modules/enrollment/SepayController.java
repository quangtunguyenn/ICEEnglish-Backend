package com.ice.iceenglish.modules.enrollment;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Nhận báo có của SePay (https://developer.sepay.vn/en/sepay-webhooks), xác thực bằng API key.
 * Tắt cho tới khi có SEPAY_API_KEY; khi tắt, quản trị viên bấm "Đã nhận tiền" bằng tay.
 */
@RestController
public class SepayController {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Transaction(Long id, String content, String transferType, Long transferAmount) {
    }

    private final EnrollmentService service;
    private final String apiKey;

    public SepayController(EnrollmentService service, @Value("${app.payment.sepay-api-key:}") String apiKey) {
        this.service = service;
        this.apiKey = apiKey.trim();
    }

    @PostMapping("/api/v1/payments/sepay")
    public Map<String, Boolean> receive(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Transaction transaction) {
        if (apiKey.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chưa bật xác nhận tự động.");
        }
        byte[] expected = ("Apikey " + apiKey).getBytes(StandardCharsets.UTF_8);
        byte[] received = (authorization == null ? "" : authorization.trim()).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, received)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sai khóa.");
        }
        if (transaction.id() != null && transaction.transferAmount() != null && "in".equalsIgnoreCase(transaction.transferType())) {
            service.bankTransfer("sepay-" + transaction.id(), transaction.content(), transaction.transferAmount());
        }
        return Map.of("success", true);
    }
}
