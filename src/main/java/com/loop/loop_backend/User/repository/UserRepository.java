package com.loop.loop_backend.User.repository;

import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Role;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUserId(String userId);

    boolean existsByUserId(String userId);

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    // 이메일 중복 검사. 탈퇴 후 개인정보 보관기간(pii_purge_at)에 남겨 둔 이메일은 빼야 다른 계정이 그 이메일로 인증할 수 있다
    boolean existsByEmailAndStatusNot(String email, Status status);

    boolean existsByEmailAndIdNotAndStatusNot(String email, Long id, Status status);

    Optional<User> findByAuthProviderAndProviderId(AuthProvider authProvider, String providerId);

    boolean existsByAuthProviderAndProviderId(AuthProvider authProvider, String providerId);

    boolean existsByNickname(String nickname);

    @Query("""
        select u from User u
        where (:status is null or u.status = :status)
          and (:role is null or u.role = :role)
          and (:q is null or lower(u.nickname) like lower(concat('%', :q, '%'))
                          or lower(u.email) like lower(concat('%', :q, '%'))
                          or lower(u.userId) like lower(concat('%', :q, '%')))
        order by u.createdAt desc
        """)
    Page<User> searchForAdmin(@Param("status") Status status,
                              @Param("role") Role role,
                              @Param("q") String q,
                              Pageable pageable);

    List<User> findByRole(Role role);

    List<User> findByStatusAndSuspendedUntilBefore(Status status, LocalDateTime cutoff);

    long countByCreatedAtAfter(LocalDateTime cutoff); // 대시보드: 주간 신규회원

    // 개인정보 보관기간이 지난 탈퇴 회원의 카카오 회원번호·이메일 삭제 (WithdrawnPiiPurgeScheduler)
    @Modifying(clearAutomatically = true)
    @Query("""
        update User u
        set u.providerId = null, u.email = null, u.piiPurgeAt = null, u.suspendedOnWithdraw = false
        where u.status = :status and u.piiPurgeAt <= :now
        """)
    int purgeWithdrawnPii(@Param("status") Status status, @Param("now") LocalDateTime now);

    // 가입 미완료 계정: 약관 동의 미완료 또는 이메일 미인증이면서 생성일이 cutoff 이전인 활성 계정
    @Query("""
        select u from User u
        where u.status = :status
          and u.createdAt < :cutoff
          and (u.agreementsCompleted = false or u.email is null)
        """)
    List<User> findIncompleteRegistrations(@Param("status") Status status, @Param("cutoff") LocalDateTime cutoff);

    // 약관 동의 완료인데 termsVersion이 비어 있는 기존 회원을 일괄 backfill (1회성 마이그레이션)
    @Modifying(clearAutomatically = true)
    @Query("""
        update User u set u.termsVersion = :version
        where u.agreementsCompleted = true and u.termsVersion is null
        """)
    int backfillTermsVersion(@Param("version") String version);

    // 새 공연 알림(NO.47) 수신자: 설정 ON + 이메일 인증(email 존재) + 활동 중. 정지·탈퇴 계정은 받지 않는다.
    @Query("""
        select new com.loop.loop_backend.User.repository.MailRecipient(u.email, u.nickname)
        from User u
        where u.newConcertEmail = true
          and u.email is not null
          and u.status = :status
        order by u.id
        """)
    List<MailRecipient> findNewConcertMailRecipients(@Param("status") Status status);
}