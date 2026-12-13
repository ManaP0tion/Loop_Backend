package com.loop.loop_backend.Report.repository;

import com.loop.loop_backend.Report.domain.Report;
import com.loop.loop_backend.Report.domain.ReportImage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ReportImageRepository extends JpaRepository<ReportImage, Long> {

    List<ReportImage> findAllByReport(Report report);

    /** 신고 생성일이 cutoff 이전인 첨부 이미지를 일괄 삭제한다. */
    @Modifying
    @Query("delete from ReportImage ri where ri.report.createdAt < :cutoff")
    int deleteByReportCreatedAtBefore(@Param("cutoff") LocalDateTime cutoff);
}
