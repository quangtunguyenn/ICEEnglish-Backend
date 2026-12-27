package com.ice.iceenglish.modules.images;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Kho ảnh Cloudinary (gói miễn phí). Máy chủ chỉ ký phép tải lên; trình duyệt của quản trị viên gửi ảnh thẳng tới
 * Cloudinary, nên ảnh không đi qua máy chủ nhỏ của ICE. Khóa bí mật không bao giờ rời máy chủ.
 * Tắt cho tới khi có đủ CLOUDINARY_CLOUD_NAME, CLOUDINARY_API_KEY, CLOUDINARY_API_SECRET.
 */
@Slf4j
@Component
public class ImageStore {

    /** Gửi kèm tệp ảnh tới {@code uploadUrl}, giữ nguyên từng trường vì đã được ký. */
    public record Ticket(String uploadUrl, Map<String, String> fields) {
    }

    public record Image(String id, String url, int width, int height, long bytes, String createdAt) {
    }

    /** {@code next} là null khi đã hết ảnh. */
    public record Page(List<Image> images, String next) {
    }

    protected record Reply(int status, String body) {
    }

    private static final String FOLDER = "ice/";
    private static final Pattern ID = Pattern.compile("ice/[a-z0-9-]{1,80}");
    /** Ảnh mới có mã nhỏ hơn, vì Cloudinary liệt kê theo thứ tự mã. */
    private static final long NEWEST_FIRST = 9_999_999_999L;
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final ObjectMapper mapper;
    private final String cloud;
    private final String apiKey;
    private final String secret;
    private final Pattern ownUrl;
    private final SecureRandom random = new SecureRandom();

    public ImageStore(ObjectMapper mapper,
            @Value("${app.images.cloud-name:}") String cloud,
            @Value("${app.images.api-key:}") String apiKey,
            @Value("${app.images.api-secret:}") String secret) {
        this.mapper = mapper;
        String name = cloud.trim();
        String key = apiKey.trim();
        String hidden = secret.trim();
        boolean usable = name.matches("[A-Za-z0-9_-]+") && key.matches("\\d+") && hidden.matches("[A-Za-z0-9_-]+");
        if (!usable && !(name + key + hidden).isEmpty()) {
            log.warn("Kho ảnh chưa bật: thiếu hoặc sai một trong ba biến CLOUDINARY_CLOUD_NAME, CLOUDINARY_API_KEY, "
                    + "CLOUDINARY_API_SECRET.");
        }
        this.cloud = usable ? name : "";
        this.apiKey = usable ? key : "";
        this.secret = usable ? hidden : "";
        this.ownUrl = Pattern.compile("https://res\\.cloudinary\\.com/" + Pattern.quote(this.cloud)
                + "/image/upload/v\\d+/ice/[a-z0-9-]{1,80}\\.(jpg|png|webp)");
    }

    public boolean isEnabled() {
        return !cloud.isEmpty();
    }

    public Ticket ticket(String fileName) {
        requireEnabled();
        long now = Instant.now().getEpochSecond();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("allowed_formats", "jpg,png,webp");
        fields.put("overwrite", "false");
        fields.put("public_id", newId(fileName, now));
        fields.put("timestamp", String.valueOf(now));
        return new Ticket(api("/image/upload"), signed(fields));
    }

    public Page list(String cursor) {
        requireEnabled();
        String query = "?prefix=" + encode(FOLDER) + "&max_results=30"
                + (cursor == null || cursor.isBlank() ? "" : "&next_cursor=" + encode(cursor));
        String login = Base64.getEncoder().encodeToString((apiKey + ":" + secret).getBytes(StandardCharsets.UTF_8));
        JsonNode body = read(HttpRequest.newBuilder(URI.create(api("/resources/image/upload") + query)).timeout(TIMEOUT)
                .header("Authorization", "Basic " + login).GET().build());
        List<Image> images = new ArrayList<>();
        for (JsonNode item : body.path("resources")) {
            images.add(new Image(item.path("public_id").asText(), item.path("secure_url").asText(),
                    item.path("width").asInt(), item.path("height").asInt(), item.path("bytes").asLong(),
                    item.path("created_at").asText()));
        }
        return new Page(images, body.path("next_cursor").asText(null));
    }

    /** Xóa cả bản đang lưu tạm trên mạng phân phối. Ảnh đã mất từ trước cũng coi như xóa xong. */
    public void delete(String id) {
        requireEnabled();
        if (!isId(id)) {
            throw problem(HttpStatus.BAD_REQUEST, "Mã ảnh chưa đúng.");
        }
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("invalidate", "true");
        fields.put("public_id", id);
        fields.put("timestamp", String.valueOf(Instant.now().getEpochSecond()));
        String form = signed(fields).entrySet().stream()
                .map(field -> field.getKey() + "=" + encode(field.getValue())).collect(Collectors.joining("&"));
        String result = read(HttpRequest.newBuilder(URI.create(api("/image/destroy"))).timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build()).path("result").asText();
        if (!result.equals("ok") && !result.equals("not found")) {
            throw problem(HttpStatus.BAD_GATEWAY, "Cloudinary chưa xóa được ảnh này. Bạn thử lại sau ít phút.");
        }
    }

    static boolean isId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    /** Trả về null khi để trống (gỡ ảnh); chỉ nhận ảnh nằm trong kho của ICE. */
    public String ownUrlOrNull(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        requireEnabled();
        if (!ownUrl.matcher(url).matches()) {
            throw problem(HttpStatus.BAD_REQUEST, "Ảnh này không nằm trong kho ảnh của ICE.");
        }
        return url;
    }

    private String newId(String fileName, long now) {
        String base = fileName == null ? "" : fileName.replaceFirst("\\.[A-Za-z0-9]{1,5}$", "");
        String slug = Normalizer.normalize(base.toLowerCase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        slug = slug.substring(0, Math.min(40, slug.length())).replaceAll("-+$", "");
        byte[] tail = new byte[4];
        random.nextBytes(tail);
        return FOLDER + (NEWEST_FIRST - now) + (slug.isEmpty() ? "" : "-" + slug) + "-" + HexFormat.of().formatHex(tail);
    }

    private Map<String, String> signed(Map<String, String> fields) {
        Map<String, String> all = new LinkedHashMap<>(fields);
        all.put("signature", sign(fields, secret));
        all.put("api_key", apiKey);
        return all;
    }

    /** Các trường xếp theo tên, nối bằng &amp;, thêm khóa bí mật vào cuối rồi băm SHA-1, đúng cách Cloudinary quy định. */
    static String sign(Map<String, String> fields, String secret) {
        String text = new TreeMap<>(fields).entrySet().stream()
                .map(field -> field.getKey() + "=" + field.getValue()).collect(Collectors.joining("&"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1")
                    .digest((text + secret).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private JsonNode read(HttpRequest request) {
        Reply reply;
        try {
            reply = call(request);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw problem(HttpStatus.BAD_GATEWAY, "Chưa kết nối được Cloudinary. Bạn thử lại sau ít phút.");
        } catch (IOException failure) {
            throw problem(HttpStatus.BAD_GATEWAY, "Chưa kết nối được Cloudinary. Bạn thử lại sau ít phút.");
        }
        if (reply.status() >= 300) {
            log.warn("Cloudinary trả lời mã {}.", reply.status());
            throw switch (reply.status()) {
                case 401, 403 -> problem(HttpStatus.BAD_GATEWAY,
                        "Cloudinary không nhận khóa này. Bạn kiểm tra lại ba biến CLOUDINARY trên Render.");
                case 420, 429 -> problem(HttpStatus.BAD_GATEWAY,
                        "Cloudinary đang giới hạn số lần xem trong một giờ. Bạn quay lại sau nhé.");
                default -> problem(HttpStatus.BAD_GATEWAY, "Cloudinary đang trục trặc. Bạn thử lại sau ít phút.");
            };
        }
        try {
            return mapper.readTree(reply.body());
        } catch (JsonProcessingException unreadable) {
            throw problem(HttpStatus.BAD_GATEWAY, "Cloudinary đang trục trặc. Bạn thử lại sau ít phút.");
        }
    }

    protected Reply call(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()
                .send(request, HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body());
    }

    private void requireEnabled() {
        if (!isEnabled()) {
            throw problem(HttpStatus.CONFLICT, "Kho ảnh chưa bật. Bạn thêm khóa Cloudinary trên Render trước nhé.");
        }
    }

    private String api(String path) {
        return "https://api.cloudinary.com/v1_1/" + cloud + path;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static ResponseStatusException problem(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
