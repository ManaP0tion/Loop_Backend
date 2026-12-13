package com.loop.loop_backend.Mail.repository;

import com.loop.loop_backend.Mail.domain.MailLog;
import com.loop.loop_backend.Mail.domain.MailType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface MailLogRepository extends JpaRepository<MailLog, Long> {

    @Query("""
        select m from MailLog m
        where (:type is null or m.type = :type)
          and (:success is null or m.success = :success)
        order by m.sentAt desc
        """)
    Page<MailLog> searchForAdmin(@Param("type") MailType type,
                                 @Param("success") Boolean success,
                                 Pageable pageable);

    /** 발송일이 cutoff 이전인 메일 로그를 일괄 삭제하고 삭제 건수를 반환한다. */
    @Modifying
    @Query("delete from MailLog m where m.sentAt < :cutoff")
    int deleteBySentAtBefore(@Param("cutoff") LocalDateTime cutoff);
}
