package com.loop.loop_backend.Report.repository;

import com.loop.loop_backend.Report.domain.SanctionRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface SanctionRecordRepository extends JpaRepository<SanctionRecord, Long> {

    List<SanctionRecord> findByTargetUser_IdOrderByProcessedAtDesc(Long targetUserId);

    boolean existsByTargetUser_Id(Long targetUserId);

    /** 처리일이 cutoff 이전인 제재 기록을 삭제한다. */
    @Modifying
    @Query("delete from SanctionRecord s where s.processedAt < :cutoff")
    int deleteByProcessedAtBefore(@Param("cutoff") LocalDateTime cutoff);

    /** 삭제 예정인 신고(createdAt < cutoff)를 참조하는 제재 기록의 report FK를 null로 해제한다. */
    @Modifying
    @Query("update SanctionRecord s set s.report = null where s.report.createdAt < :cutoff")
    int unlinkOldReports(@Param("cutoff") LocalDateTime cutoff);
}