package com.loop.loop_backend.Report.repository;

import com.loop.loop_backend.Report.domain.AppealStatus;
import com.loop.loop_backend.Report.domain.Report;
import com.loop.loop_backend.Report.domain.ReportStatus;
import com.loop.loop_backend.User.domain.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface ReportRepository extends JpaRepository<Report, Long> {

    boolean existsByReporterAndTargetUser(User reporter, User targetUser);

    boolean existsByReporter_IdAndTargetUser_Id(Long reporterId, Long targetUserId);

    // 대시보드: 처리 대기 신고(접수+처리중) / 대기 중 이의제기
    long countByStatusIn(java.util.Collection<ReportStatus> statuses);

    long countByAppealStatus(AppealStatus appealStatus);

    @Query("""
        select r from Report r
        where (:status is null or r.status = :status)
          and (:appeal is null or r.appealStatus = :appeal)
        order by r.createdAt desc
        """)
    Page<Report> searchForAdmin(@Param("status") ReportStatus status,
                                @Param("appeal") AppealStatus appeal,
                                Pageable pageable);

    /** 생성일이 cutoff 이전인 신고를 삭제하고 건수를 반환한다. FK(ReportImage, SanctionRecord)를 먼저 정리한 뒤 호출할 것. */
    @Modifying
    @Query("delete from Report r where r.createdAt < :cutoff")
    int deleteByCreatedAtBefore(@Param("cutoff") LocalDateTime cutoff);
}