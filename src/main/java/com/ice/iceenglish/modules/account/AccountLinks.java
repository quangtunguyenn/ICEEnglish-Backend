package com.ice.iceenglish.modules.account;

import com.ice.iceenglish.modules.account.AccountLink.Purpose;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/** Cấp và dùng các đường dẫn một lần. */
@Component
@RequiredArgsConstructor
public class AccountLinks {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AccountLinkRepository repository;
    private final Clock serverClock;

    /** Trả về mã thật, chỉ có ở thời điểm này. Đường dẫn cùng loại cấp trước đó hết hiệu lực. */
    @Transactional
    public String issue(Purpose purpose, UUID userId, String email, Duration validFor) {
        LocalDateTime now = now();
        // Đường dẫn kích hoạt được giữ song song: một cái gửi email (có ghi địa chỉ), một cái hiện trên trang ghi danh
        // hoặc đưa cho quản trị viên (không ghi địa chỉ, vì mở nó không chứng minh được ai là chủ hộp thư).
        if (purpose != Purpose.ACTIVATE) {
            repository.retire(userId, purpose, now);
        }
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        repository.save(AccountLink.builder().tokenHash(hash(token)).purpose(purpose).userId(userId).email(email)
                .createdAt(now).expiresAt(now.plus(validFor)).build());
        return token;
    }

    @Transactional(readOnly = true)
    public AccountLink inspect(String token) {
        return requireUsable(repository.findById(hash(token)).orElse(null));
    }

    /** Khóa dòng rồi đánh dấu đã dùng, để bấm hai lần cùng lúc cũng chỉ có một lần thành công. */
    @Transactional
    public AccountLink consume(String token) {
        AccountLink link = requireUsable(repository.findLocked(hash(token)).orElse(null));
        link.setUsedAt(now());
        return link;
    }

    @Transactional
    public void retireAll(UUID userId) {
        for (Purpose purpose : new Purpose[] { Purpose.RESET, Purpose.ACTIVATE }) {
            repository.retire(userId, purpose, now());
        }
    }

    private AccountLink requireUsable(AccountLink link) {
        if (link == null || link.getUsedAt() != null || !now().isBefore(link.getExpiresAt())) {
            throw new ResponseStatusException(HttpStatus.GONE,
                    "Đường dẫn này đã dùng hoặc hết hạn. Bạn xin đường dẫn mới nhé.");
        }
        return link;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS);
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((token == null ? "" : token.trim()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
