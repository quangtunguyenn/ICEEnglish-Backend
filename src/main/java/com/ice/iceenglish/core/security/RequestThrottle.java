package com.ice.iceenglish.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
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

    private final Cache<String, AtomicInteger> counters = Caffeine.newBuilder()
            .maximumSize(20_000)
            .expireAfterWrite(WINDOW)
            .build();

    /** Trả về false khi {@code key} đã dùng hết {@code limit} lượt trong cửa sổ hiện tại. */
    public boolean tryAcquire(String key, int limit) {
        return counters.get(key, ignored -> new AtomicInteger()).incrementAndGet() <= limit;
    }

    /** Máy chủ đứng sau proxy nên địa chỉ thật nằm ở phần tử đầu của X-Forwarded-For. */
    public static String clientAddress(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) {
            return request.getRemoteAddr();
        }
        String first = forwarded.split(",", 2)[0].trim();
        return first.length() > 64 ? first.substring(0, 64) : first;
    }
}
