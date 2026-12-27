package com.ice.iceenglish.core.mail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ice.iceenglish.core.time.ServerTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gửi email qua HTTP API của Resend (miễn phí 100 thư mỗi ngày). Render gói miễn phí chặn cổng SMTP nên không dùng
 * SMTP được. Tắt cho tới khi có RESEND_API_KEY. Lỗi gửi thư không bao giờ làm hỏng thao tác của học sinh.
 */
@Slf4j
@Component
public class Mailer {

    /**
     * Mật khẩu và kích hoạt được dùng hết hạn mức. Thư mà người lạ có thể khiến máy chủ gửi hàng loạt (chào mừng,
     * xác nhận email, giữ chỗ) chừa lại một phần tư; thư nhắc chỉ được dùng 60%.
     */
    public enum Priority {
        ESSENTIAL(100), NORMAL(75), REMINDER(60);

        private final int percent;

        Priority(int percent) {
            this.percent = percent;
        }
    }

    private static final URI ENDPOINT = URI.create("https://api.resend.com/emails");
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final ObjectMapper mapper;
    private final String apiKey;
    private final String from;
    private final String replyTo;
    private final int dailyLimit;
    private LocalDate day = LocalDate.EPOCH;
    private int sentToday;

    public Mailer(ObjectMapper mapper,
            @Value("${app.mail.resend-api-key:}") String apiKey,
            @Value("${app.mail.from:ICE English <hoc@iceenglish.vn>}") String from,
            @Value("${app.mail.reply-to:}") String replyTo,
            @Value("${app.mail.daily-limit:95}") int dailyLimit) {
        this.mapper = mapper;
        this.apiKey = apiKey.trim();
        this.from = from.trim();
        this.replyTo = replyTo.trim();
        this.dailyLimit = dailyLimit;
    }

    public boolean isEnabled() {
        return !apiKey.isEmpty();
    }

    /** Gửi nền. Trả về false khi email đang tắt hoặc đã hết hạn mức trong ngày. */
    public boolean send(String to, Mail mail, Priority priority) {
        if (!isEnabled() || to == null || !reserve(priority)) {
            return false;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", from);
        body.put("to", List.of(to));
        body.put("subject", mail.subject());
        body.put("html", mail.html());
        body.put("text", mail.text());
        if (!replyTo.isEmpty()) {
            body.put("reply_to", replyTo);
        }
        if (mail.unsubscribeUrl() != null) {
            body.put("headers", Map.of("List-Unsubscribe", "<" + mail.unsubscribeUrl() + ">"));
        }
        try {
            deliver(mapper.writeValueAsString(body));
            return true;
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    protected void deliver(String json) {
        HttpRequest request = HttpRequest.newBuilder(ENDPOINT).timeout(TIMEOUT)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
        HttpClient.newBuilder().connectTimeout(TIMEOUT).build()
                .sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .whenComplete((response, failure) -> {
                    // Không ghi địa chỉ người nhận vào log.
                    if (failure != null) {
                        log.warn("Không gửi được email: {}", failure.getClass().getSimpleName());
                    } else if (response.statusCode() >= 300) {
                        String reason = response.body() == null ? "" : response.body();
                        log.warn("Resend từ chối email, mã {}: {}", response.statusCode(),
                                reason.substring(0, Math.min(200, reason.length())));
                    }
                });
    }

    private synchronized boolean reserve(Priority priority) {
        LocalDate today = LocalDate.now(ServerTime.CLOCK);
        if (!today.equals(day)) {
            day = today;
            sentToday = 0;
        }
        int limit = dailyLimit * priority.percent / 100;
        if (sentToday >= limit) {
            log.warn("Đã hết hạn mức {} email loại {} trong ngày.", limit, priority);
            return false;
        }
        sentToday++;
        return true;
    }
}
