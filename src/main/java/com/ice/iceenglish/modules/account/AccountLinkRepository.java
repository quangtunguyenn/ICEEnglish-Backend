package com.ice.iceenglish.modules.account;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

public interface AccountLinkRepository extends JpaRepository<AccountLink, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from AccountLink l where l.tokenHash = :hash")
    Optional<AccountLink> findLocked(@Param("hash") String hash);

    @Modifying
    @Query("update AccountLink l set l.usedAt = :now where l.userId = :userId and l.purpose = :purpose and l.usedAt is null")
    int retire(@Param("userId") UUID userId, @Param("purpose") AccountLink.Purpose purpose, @Param("now") LocalDateTime now);

    @Modifying
    @Query("delete from AccountLink l where l.expiresAt < :before")
    int deleteExpired(@Param("before") LocalDateTime before);
}
