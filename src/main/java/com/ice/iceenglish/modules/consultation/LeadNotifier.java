package com.ice.iceenglish.modules.consultation;

import com.ice.iceenglish.core.mail.Mail;
import com.ice.iceenglish.core.mail.Mailer;
import com.ice.iceenglish.modules.consultation.ConsultationDtos.Response;
import com.ice.iceenglish.modules.site.SiteSettingsService;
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
 * Báo ngay cho người phụ trách của ICE English khi có đăng ký tư vấn, ghi danh hay chuyển khoản mới: qua Telegram
 * (khi có bot token và chat id) và qua email (khi đã điền email nhận thông báo trong mục Cài đặt).
 * Tin nhắn không chứa họ tên và số điện thoại; người phụ trách mở trang quản trị để xem.
 */
@Slf4j
@Component
public class LeadNotifier {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final String botToken;
    private final String chatId;
    private final String adminUrl;
    private final Mailer mailer;
    private final SiteSettingsService site;

    public LeadNotifier(@Value("${app.lead.telegram-bot-token:}") String botToken,
            @Value("${app.lead.telegram-chat-id:}") String chatId,
            @Value("${app.lead.admin-url:https://iceenglish.vn/quan-tri}") String adminUrl,
            Mailer mailer, SiteSettingsService site) {
        this.botToken = botToken.trim();
        this.chatId = chatId.trim();
        this.adminUrl = adminUrl.trim();
        this.mailer = mailer;
        this.site = site;
    }

    boolean isEnabled() {
        return !botToken.isEmpty() && !chatId.isEmpty();
    }

    public void newLead(Response lead) {
        message(message(lead));
    }

    /** Gửi nền; lỗi gửi tin không bao giờ làm hỏng thao tác của học sinh. */
    public void message(String text) {
        try {
            if (!isEnabled() && (!mailer.isEnabled() || site.current().info().notifyEmail() == null)) {
                log.warn("Chưa có email hay Telegram nhận thông báo, tin này chỉ nằm trong nhật ký: {}", text);
                return;
            }
            email(text);
            if (isEnabled()) {
                telegram(text + "\n" + adminUrl);
            }
        } catch (RuntimeException exception) {
            log.warn("Bỏ qua thông báo cho người phụ trách: {}", exception.getClass().getSimpleName());
        }
    }

    private void email(String text) {
        if (!mailer.isEnabled()) {
            return;
        }
        String to = site.current().info().notifyEmail();
        if (to != null) {
            mailer.send(to, Mail.about(text.split("[.,\\n]", 2)[0]).title("Có việc mới trên website")
                    .paragraph(text).button("Mở trang quản trị", adminUrl).build(), Mailer.Priority.NORMAL);
        }
    }

    private void telegram(String text) {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("https://api.telegram.org/bot" + botToken + "/sendMessage"))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("chat_id=" + encode(chatId) + "&text=" + encode(text)))
                .build();
        HttpClient.newBuilder().connectTimeout(TIMEOUT).build()
                .sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .whenComplete((response, failure) -> {
                    // Không ghi nội dung lỗi vì địa chỉ gọi có chứa token.
                    if (failure != null) {
                        log.warn("Không gửi được thông báo Telegram: {}", failure.getClass().getSimpleName());
                    } else if (response.statusCode() != 200) {
                        log.warn("Telegram từ chối thông báo, mã {}", response.statusCode());
                    }
                });
    }

    String message(Response lead) {
        return "ICE English có đăng ký tư vấn mới.\nSinh năm " + lead.bod() + ", mục tiêu "
                + lead.targetGrade().stripTrailingZeros().toPlainString().replace('.', ',') + " điểm."
                + (lead.note() == null ? "" : "\n" + lead.note())
                + "\nMở trang quản trị để gọi lại sớm.";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
