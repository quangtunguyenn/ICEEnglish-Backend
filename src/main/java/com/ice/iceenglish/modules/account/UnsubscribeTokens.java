package com.ice.iceenglish.modules.account;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/** Đường dẫn tắt thư trong mỗi email: có chữ ký nên không cần đăng nhập, và chỉ dùng để tắt thư. */
@Component
public class UnsubscribeTokens {

    private final byte[] secret;

    public UnsubscribeTokens(@Value("${application.security.jwt.secret-key}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String create(UUID userId) {
        return userId + "." + sign(userId);
    }

    Optional<UUID> read(String token) {
        String[] parts = token == null ? new String[0] : token.trim().split("\\.", 2);
        if (parts.length != 2) {
            return Optional.empty();
        }
        try {
            UUID userId = UUID.fromString(parts[0]);
            boolean valid = MessageDigest.isEqual(sign(userId).getBytes(StandardCharsets.UTF_8),
                    parts[1].getBytes(StandardCharsets.UTF_8));
            return valid ? Optional.of(userId) : Optional.empty();
        } catch (IllegalArgumentException notAnId) {
            return Optional.empty();
        }
    }

    private String sign(UUID userId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] signature = mac.doFinal(("unsubscribe:" + userId).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
