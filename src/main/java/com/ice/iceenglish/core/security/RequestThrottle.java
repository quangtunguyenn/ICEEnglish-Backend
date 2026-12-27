package com.ice.iceenglish.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Chặn gửi dồn dập vào các endpoint công khai. Đếm trong bộ nhớ của từng máy chủ theo cửa sổ 10 phút,
 * không chạm database.
 */
@Component
public class RequestThrottle {

    private static final Duration WINDOW = Duration.ofMinutes(10);
    private static final String DEFAULT_ADDRESS_HEADER = "X-Forwarded-For";
    // Tĩnh vì các controller gọi clientAddress(...) không qua bean; chỉ ghi một lần lúc khởi động.
    private static volatile String addressHeader = DEFAULT_ADDRESS_HEADER;

    private final Cache<String, AtomicInteger> counters = Caffeine.newBuilder()
            .maximumSize(20_000)
            .expireAfterWrite(WINDOW)
            .build();

    public RequestThrottle(@Value("${app.security.client-address-header:" + DEFAULT_ADDRESS_HEADER + "}") String header) {
        addressHeader = header.isBlank() ? DEFAULT_ADDRESS_HEADER : header.trim();
    }

    /** Trả về false khi {@code key} đã dùng hết {@code limit} lượt trong cửa sổ hiện tại. */
    public boolean tryAcquire(String key, int limit) {
        return counters.get(key, ignored -> new AtomicInteger()).incrementAndGet() <= limit;
    }

    /**
     * Máy chủ đứng sau proxy nên lấy phần tử đầu của header đã cấu hình. Với X-Forwarded-For, người gửi tự thêm được
     * phần tử đầu này, nên chỉ xem đây là lớp chặn thô; nên đổi sang header do chính proxy ghi (docs/free-deployment.md).
     */
    public static String clientAddress(HttpServletRequest request) {
        String forwarded = request.getHeader(addressHeader);
        if (forwarded == null || forwarded.isBlank()) {
            return request.getRemoteAddr();
        }
        String first = forwarded.split(",", 2)[0].trim();
        return first.length() > 64 ? first.substring(0, 64) : first;
    }
}
