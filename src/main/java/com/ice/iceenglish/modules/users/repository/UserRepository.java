package com.ice.iceenglish.modules.users.repository;


import com.ice.iceenglish.modules.users.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {
    
    // Tự động sinh câu lệnh: SELECT count(*) FROM users WHERE username = ?
    boolean existsByUsername(String username);
    
    // Tự động sinh câu lệnh: SELECT * FROM users WHERE username = ?
    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    Optional<User> findByGoogleSub(String googleSub);

    boolean existsByEmail(String email);

    /** Phiên còn dùng được: tài khoản đang mở và phiên không cấp trước lần đổi mật khẩu gần nhất. */
    @Query("""
            select count(u) > 0 from User u
            where u.id = :id and u.username = :username and u.isActive = true
              and (u.sessionsValidFrom is null or u.sessionsValidFrom <= :issuedAt)""")
    boolean isSessionValid(@Param("id") UUID id, @Param("username") String username,
            @Param("issuedAt") LocalDateTime issuedAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.email = :email")
    Optional<User> findByEmailForUpdate(@Param("email") String email);

    /** Chỉ ghi đúng một cột, vì trang nào cũng tải hồ sơ và có thể trùng lúc tài khoản đang được sửa. */
    @Transactional
    @Modifying
    @Query("update User u set u.lastSeenAt = :now where u.id = :id")
    void touch(@Param("id") UUID id, @Param("now") LocalDateTime now);

    long countByRole(String role);

    long countByStudentIrnStartingWith(String prefix);

    boolean existsByStudentIrn(String studentIrn);

    @Query("select u from User u where upper(trim(u.role)) = 'STUDENT' order by u.createdAt desc, u.id desc")
    List<User> findAllStudents();

    @Query("select u from User u where u.id = :id and upper(trim(u.role)) = 'STUDENT'")
    Optional<User> findStudentById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id and upper(trim(u.role)) = 'STUDENT'")
    Optional<User> findStudentByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.username = :username")
    Optional<User> findByUsernameForUpdate(@Param("username") String username);
}