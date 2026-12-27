package com.ice.iceenglish.core.security;

import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cache ngắn hạn username -> role để filter JWT không phải truy vấn DB ở mọi request.
 * Kiểm tra trạng thái hoạt động trong DB ở mỗi request; đổi role thì gọi {@link #evictAfterCommit}, nếu không
 * thay đổi chỉ có hiệu lực sau tối đa {@code ttl} giây.
 */
@Component
public class UserRoleCache {

    private static final int MAX_ENTRIES = 20_000;
    private static final LocalDateTime UNKNOWN_ISSUE_TIME = LocalDateTime.of(1970, 1, 1, 0, 0);

    private record Entry(UUID userId, String role, long expiresAtNanos) {}

    private final UserRepository userRepository;
    private final long ttlNanos;
    private final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();

    public UserRoleCache(UserRepository userRepository,
                         @Value("${app.security.role-cache-ttl-seconds:60}") long ttlSeconds) {
        this.userRepository = userRepository;
        this.ttlNanos = ttlSeconds * 1_000_000_000L;
    }

    /** Gọi khi đổi role: role mới có hiệu lực ngay khi transaction hiện tại ghi xong. */
    public void evictAfterCommit(String username) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cache.remove(username);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cache.remove(username);
            }
        });
    }

    /**
     * Role thô của user đang hoạt động, rỗng nếu user không tồn tại, bị vô hiệu hóa, hoặc phiên được cấp
     * trước lần đổi mật khẩu gần nhất.
     */
    public Optional<String> findRole(String username, UUID userId, LocalDateTime tokenIssuedAt) {
        LocalDateTime issuedAt = tokenIssuedAt == null ? UNKNOWN_ISSUE_TIME : tokenIssuedAt;
        long now = System.nanoTime();
        Entry cached = cache.get(username);
        if (cached != null && cached.userId().equals(userId) && now - cached.expiresAtNanos() < 0) {
            if (userRepository.isSessionValid(userId, username, issuedAt)) {
                return Optional.of(cached.role());
            }
            cache.remove(username, cached);
            return Optional.empty();
        }
        Optional<String> role = userRepository.findByUsername(username)
                .filter(user -> userId.equals(user.getId()) && Boolean.TRUE.equals(user.getIsActive()))
                .filter(user -> user.getSessionsValidFrom() == null || !user.getSessionsValidFrom().isAfter(issuedAt))
                .map(User::getRole);
        if (role.isPresent() && ttlNanos > 0) {
            if (cache.size() >= MAX_ENTRIES) {
                cache.clear();
            }
            cache.put(username, new Entry(userId, role.get(), now + ttlNanos));
        } else if (cached != null && cached.userId().equals(userId)) {
            cache.remove(username);
        }
        return role;
    }
}
