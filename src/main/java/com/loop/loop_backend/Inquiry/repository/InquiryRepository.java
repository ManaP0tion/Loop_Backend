package com.loop.loop_backend.Inquiry.repository;

import com.loop.loop_backend.Inquiry.domain.Inquiry;
import com.loop.loop_backend.Inquiry.domain.InquiryStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface InquiryRepository extends JpaRepository<Inquiry, Long> {

    long countByCreatedAtAfter(java.time.LocalDateTime cutoff); // 대시보드: 주간 신규 문의

    /** 생성일이 cutoff 이전인 문의를 삭제한다. */
    @Modifying
    @Query("delete from Inquiry i where i.createdAt < :cutoff")
    int deleteByCreatedAtBefore(@Param("cutoff") LocalDateTime cutoff);

    long countByStatus(InquiryStatus status);

    // 대시보드: 완료(DONE) 제외한 진행 중 문의 수 (레거시 null = 진행 중 포함)
    default long countPending() {
        return count() - countByStatus(InquiryStatus.DONE);
    }
}