package com.ice.iceenglish.modules.enrollment;

import com.ice.iceenglish.modules.enrollment.Enrollment.Status;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnrollmentRepository extends JpaRepository<Enrollment, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Enrollment e where e.id = :id")
    Optional<Enrollment> findLocked(@Param("id") UUID id);

    Optional<Enrollment> findByCode(String code);

    boolean existsByCode(String code);

    boolean existsByPaymentRef(String paymentRef);

    List<Enrollment> findTop300ByOrderByCreatedAtDesc();

    Optional<Enrollment> findFirstByPhoneAndFullNameIgnoreCaseAndStatusInAndCreatedAtAfterOrderByCreatedAtDesc(
            String phone, String fullName, Collection<Status> statuses, LocalDateTime since);
}
