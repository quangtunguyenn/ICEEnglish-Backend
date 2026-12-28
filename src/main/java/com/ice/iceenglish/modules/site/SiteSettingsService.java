package com.ice.iceenglish.modules.site;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.ice.iceenglish.core.cache.CacheRegistry;
import com.ice.iceenglish.core.mail.Mailer;
import com.ice.iceenglish.modules.account.AccountRules;
import com.ice.iceenglish.modules.images.ImageStore;
import com.ice.iceenglish.modules.site.SiteInfo.Bank;
import com.ice.iceenglish.modules.site.SiteInfo.Campaign;
import com.ice.iceenglish.modules.site.SiteInfo.Teacher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

@Service
public class SiteSettingsService {

    /** Trạng thái các dịch vụ kèm theo, để trang quản trị chỉ ra việc còn thiếu. */
    public record Services(boolean email, boolean telegram, boolean autoPayment, boolean images) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record View(SiteInfo info, String teacherPhotoVersion, String teacherPhotoUrl, Services services, LocalDateTime updatedAt) {
    }

    public record SaveRequest(SiteInfo info) {
    }

    private static final int MAX_PHOTO_BYTES = 300_000;
    private static final Pattern GOOGLE_CLIENT_ID = Pattern.compile("[0-9]+-[a-z0-9]+\\.apps\\.googleusercontent\\.com");
    private static final java.util.Set<String> VIDEO_HOSTS =
            java.util.Set.of("tiktok.com", "facebook.com", "fb.watch", "youtube.com", "youtu.be");
    private static final Pattern BANK_BIN = Pattern.compile("\\d{6}");
    private static final Pattern BANK_ACCOUNT = Pattern.compile("[0-9A-Za-z]{4,19}");

    private final SiteSettingsRepository repository;
    private final ObjectMapper mapper;
    private final CacheRegistry cacheRegistry;
    private final Mailer mailer;
    private final ImageStore images;
    private final Clock serverClock;
    private final boolean telegram;
    private final boolean autoPayment;
    private final Cache<String, View> cache;

    public SiteSettingsService(SiteSettingsRepository repository, ObjectMapper mapper, CacheRegistry cacheRegistry,
            Mailer mailer, ImageStore images, Clock serverClock,
            @Value("${app.lead.telegram-bot-token:}") String telegramToken,
            @Value("${app.lead.telegram-chat-id:}") String telegramChat,
            @Value("${app.payment.sepay-api-key:}") String sepayKey) {
        this.repository = repository;
        this.mapper = mapper;
        this.cacheRegistry = cacheRegistry;
        this.mailer = mailer;
        this.images = images;
        this.serverClock = serverClock;
        this.telegram = !telegramToken.isBlank() && !telegramChat.isBlank();
        this.autoPayment = !sepayKey.isBlank();
        this.cache = cacheRegistry.create(1);
    }

    public View current() {
        return cacheRegistry.getOrLoad(cache, "site", () -> repository.findById(SiteSettings.ID)
                .map(row -> new View(read(row.getData()),
                        row.getTeacherPhoto() == null ? null : Integer.toHexString(java.util.Arrays.hashCode(row.getTeacherPhoto())),
                        row.getTeacherPhotoUrl(), services(), row.getUpdatedAt()))
                .orElseGet(() -> new View(SiteInfo.empty(), null, null, services(), null)));
    }

    public View forVisitors() {
        View view = current();
        return new View(view.info().forVisitors(), view.teacherPhotoVersion(), view.teacherPhotoUrl(), view.services(),
                view.updatedAt());
    }

    /** null khi chưa bật đăng nhập bằng Google. */
    public String googleClientId() {
        return current().info().googleClientId();
    }

    @Transactional
    public void save(SiteInfo input, String username) {
        if (input == null) {
            throw AccountRules.badRequest("Thiếu nội dung cài đặt.");
        }
        SiteInfo clean = clean(input);
        SiteSettings row = row();
        row.setData(write(clean));
        store(row, username);
    }

    /**
     * Ảnh là đường dẫn trong kho Cloudinary, hoặc "data:image/webp;base64,..." do trình duyệt đã thu nhỏ khi chưa bật
     * kho ảnh. Gửi trống cả hai là gỡ ảnh.
     */
    @Transactional
    public void saveTeacherPhoto(String dataUrl, String url, String username) {
        SiteSettings row = row();
        row.setTeacherPhotoUrl(images.ownUrlOrNull(url));
        if (row.getTeacherPhotoUrl() != null || dataUrl == null || dataUrl.isBlank()) {
            row.setTeacherPhoto(null);
        } else {
            String prefix = "data:image/webp;base64,";
            byte[] photo;
            try {
                if (!dataUrl.startsWith(prefix)) {
                    throw new IllegalArgumentException();
                }
                photo = Base64.getDecoder().decode(dataUrl.substring(prefix.length()));
            } catch (IllegalArgumentException invalid) {
                throw AccountRules.badRequest("Ảnh chưa đúng định dạng.");
            }
            boolean webp = photo.length > 12 && photo[0] == 'R' && photo[1] == 'I' && photo[2] == 'F' && photo[3] == 'F'
                    && photo[8] == 'W' && photo[9] == 'E' && photo[10] == 'B' && photo[11] == 'P';
            if (!webp || photo.length > MAX_PHOTO_BYTES) {
                throw AccountRules.badRequest("Ảnh chưa đúng định dạng hoặc quá nặng.");
            }
            row.setTeacherPhoto(photo);
        }
        store(row, username);
    }

    @Transactional(readOnly = true)
    public byte[] teacherPhoto() {
        return repository.findById(SiteSettings.ID).map(SiteSettings::getTeacherPhoto)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chưa có ảnh giảng viên."));
    }

    private SiteSettings row() {
        return repository.findById(SiteSettings.ID).orElseGet(() -> {
            SiteSettings created = new SiteSettings();
            created.setData("{}");
            return created;
        });
    }

    private void store(SiteSettings row, String username) {
        row.setUpdatedAt(LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS));
        row.setUpdatedBy(username);
        repository.save(row);
        cacheRegistry.evictAfterCommit(cache);
    }

    private Services services() {
        return new Services(mailer.isEnabled(), telegram, autoPayment, images.isEnabled());
    }

    static SiteInfo clean(SiteInfo input) {
        Teacher teacher = input.teacher() == null || text(input.teacher().name(), 100, "Tên giảng viên") == null ? null
                : new Teacher(text(input.teacher().name(), 100, "Tên giảng viên"),
                        text(input.teacher().bio(), 600, "Giới thiệu giảng viên"));
        String zalo = text(input.zalo(), 200, "Đường dẫn Zalo");
        if (zalo != null) {
            String phone = AccountRules.phoneOrNull(zalo);
            zalo = phone != null ? "https://zalo.me/" + phone : zalo;
            if (!zalo.matches("https://zalo\\.me/[A-Za-z0-9_./-]+")) {
                throw AccountRules.badRequest("Zalo: điền số điện thoại hoặc đường dẫn bắt đầu bằng https://zalo.me/.");
            }
        }
        String googleClientId = text(input.googleClientId(), 200, "Mã Google");
        if (googleClientId != null && !GOOGLE_CLIENT_ID.matcher(googleClientId).matches()) {
            throw AccountRules.badRequest("Mã Google phải kết thúc bằng .apps.googleusercontent.com.");
        }
        return new SiteInfo(teacher, text(input.schedule(), 200, "Lịch học"), text(input.openingDate(), 100, "Khai giảng"),
                text(input.trial(), 200, "Học thử"), text(input.notice(), 160, "Thông báo"), zalo,
                text(input.address(), 250, "Địa chỉ"), text(input.legalName(), 200, "Tên đơn vị"), bank(input.bank()),
                googleClientId, AccountRules.emailOrNull(input.notifyEmail()), campaign(input.campaign()),
                text(input.refund(), 300, "Hoàn học phí"));
    }

    private static Campaign campaign(Campaign input) {
        if (input == null) {
            return null;
        }
        List<String> schools = input.schools() == null ? List.of() : input.schools().stream()
                .map(school -> text(school, 60, "Tên trường")).filter(java.util.Objects::nonNull).distinct().toList();
        if (schools.size() > 12) {
            throw AccountRules.badRequest("Chọn tối đa 12 trường để danh sách dễ bấm.");
        }
        return new Campaign(Boolean.TRUE.equals(input.off()), schools, videoUrl(input.lessonVideo()));
    }

    /** Chỉ nhận video đặt ở TikTok, Facebook, YouTube: website không tự chứa video. */
    public static String videoUrl(String raw) {
        String url = text(raw, 300, "Đường dẫn video");
        if (url == null) {
            return null;
        }
        try {
            java.net.URI uri = java.net.URI.create(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(java.util.Locale.ROOT);
            if ("https".equals(uri.getScheme())
                    && VIDEO_HOSTS.stream().anyMatch(known -> host.equals(known) || host.endsWith("." + known))) {
                return url;
            }
        } catch (IllegalArgumentException notAnAddress) {
            // Báo lỗi chung ở dưới.
        }
        throw AccountRules.badRequest("Đường dẫn video phải là liên kết TikTok, Facebook hoặc YouTube, bắt đầu bằng https://.");
    }

    private static Bank bank(Bank input) {
        if (input == null || text(input.accountNumber(), 30, "Số tài khoản") == null) {
            return null;
        }
        String number = input.accountNumber().replaceAll("\\s", "");
        String owner = text(input.accountName(), 80, "Tên chủ tài khoản");
        String name = text(input.name(), 60, "Ngân hàng");
        if (input.bin() == null || !BANK_BIN.matcher(input.bin()).matches() || name == null) {
            throw AccountRules.badRequest("Bạn chọn ngân hàng trong danh sách nhé.");
        }
        if (!BANK_ACCOUNT.matcher(number).matches()) {
            throw AccountRules.badRequest("Số tài khoản chưa đúng.");
        }
        if (owner == null) {
            throw AccountRules.badRequest("Điền tên chủ tài khoản để người chuyển đối chiếu.");
        }
        return new Bank(input.bin(), name, number, owner);
    }

    private static String text(String value, int max, String label) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        if (text.length() > max) {
            throw AccountRules.badRequest(label + " dài quá, tối đa " + max + " ký tự.");
        }
        return text;
    }

    private SiteInfo read(String json) {
        try {
            return mapper.readValue(json, SiteInfo.class);
        } catch (JsonProcessingException damaged) {
            return SiteInfo.empty();
        }
    }

    private String write(SiteInfo info) {
        try {
            return mapper.writeValueAsString(info);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
