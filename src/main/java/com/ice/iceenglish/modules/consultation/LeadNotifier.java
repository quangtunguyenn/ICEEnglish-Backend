package com.ice.iceenglish.modules.consultation;

import com.ice.iceenglish.modules.consultation.ConsultationDtos.Response;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Báo ngay cho ICE English qua Telegram khi có đăng ký tư vấn mới. Tắt mặc định, chỉ bật khi cấu hình đủ
 * bot token và chat id. Tin nhắn không chứa họ tên và số điện thoại; người phụ trách mở trang quản trị để xem.
 */
@Slf4j
@Component
public class LeadNotifier {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final String botToken;
    private final String chatId;
    private final String adminUrl;

    public LeadNotifier(@Value("${app.lead.telegram-bot-token:}") String botToken,
            @Value("${app.lead.telegram-chat-id:}") String chatId,
            @Value("${app.lead.admin-url:https://iceenglish.vn/quan-tri}") String adminUrl) {
        this.botToken = botToken.trim();
        this.chatId = chatId.trim();
        this.adminUrl = adminUrl.trim();
    }

    boolean isEnabled() {
        return !botToken.isEmpty() && !chatId.isEmpty();
    }

    /** Gửi nền; lỗi gửi tin không bao giờ làm hỏng đăng ký của học sinh. */
    public void newLead(Response lead) {
        if (!isEnabled()) {
            return;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("https://api.telegram.org/bot" + botToken + "/sendMessage"))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("chat_id=" + encode(chatId) + "&text=" + encode(message(lead))))
                    .build();
            HttpClient.newBuilder().connectTimeout(TIMEOUT).build()
                    .sendAsync(request, HttpResponse.BodyHandlers.discarding())
                    .whenComplete((response, failure) -> {
                        // Không ghi nội dung lỗi vì địa chỉ gọi có chứa token.
                        if (failure != null) {
                            log.warn("Không gửi được thông báo đăng ký tư vấn: {}", failure.getClass().getSimpleName());
                        } else if (response.statusCode() != 200) {
                            log.warn("Telegram từ chối thông báo đăng ký tư vấn, mã {}", response.statusCode());
                        }
                    });
        } catch (IllegalArgumentException exception) {
            log.warn("Cấu hình Telegram không hợp lệ, bỏ qua thông báo đăng ký tư vấn.");
        }
    }

    String message(Response lead) {
        return "ICE English có đăng ký tư vấn mới.\nSinh năm " + lead.bod() + ", mục tiêu "
                + lead.targetGrade().stripTrailingZeros().toPlainString().replace('.', ',')
                + " điểm.\nMở trang quản trị để gọi lại sớm: " + adminUrl;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
