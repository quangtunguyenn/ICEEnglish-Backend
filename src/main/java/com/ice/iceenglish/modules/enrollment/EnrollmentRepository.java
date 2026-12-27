package com.ice.iceenglish.modules.enrollment;

import com.ice.iceenglish.modules.enrollment.Enrollment.Status;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Enrollment e where e.code = :code")
    Optional<Enrollment> findByCodeLocked(@Param("code") String code);

    /** Đơn còn mở của chính tài khoản này. Khóa dòng nên đơn vừa được xác nhận học phí sẽ không lọt vào đây. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e from Enrollment e
            where e.userId = (select u.id from User u where u.username = :username)
              and e.status in :statuses and e.createdAt > :since
            order by e.createdAt desc""")
    List<Enrollment> findOpenLocked(@Param("username") String username, @Param("statuses") Collection<Status> statuses,
            @Param("since") LocalDateTime since);

    boolean existsByCode(String code);

    boolean existsByPaymentRef(String paymentRef);

    /** Đơn đã báo chuyển khoản trước, rồi tới đơn cũ nhất, để đơn ảo gửi sau không đẩy đơn thật ra ngoài. */
    @Query("select e from Enrollment e where e.status in :statuses "
            + "order by case when e.status = com.ice.iceenglish.modules.enrollment.Enrollment.Status.CLAIMED then 0 else 1 end, "
            + "e.createdAt")
    List<Enrollment> findOldest(@Param("statuses") Collection<Status> statuses, Limit limit);

    List<Enrollment> findTop300ByStatusInOrderByCreatedAtDesc(Collection<Status> statuses);
}
