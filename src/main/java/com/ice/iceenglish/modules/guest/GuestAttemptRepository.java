package com.ice.iceenglish.modules.guest;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

public interface GuestAttemptRepository extends JpaRepository<GuestAttempt, UUID> {

    /** Khoá dòng để hai request cùng phiên (chuyển part, nộp bài) không ghi đè nhau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from GuestAttempt a where a.id = :id")
    Optional<GuestAttempt> findLockedById(@Param("id") UUID id);

    long countByStartedAtAfter(LocalDateTime since);
}
