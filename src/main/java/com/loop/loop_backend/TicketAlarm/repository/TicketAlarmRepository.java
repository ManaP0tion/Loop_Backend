package com.loop.loop_backend.TicketAlarm.repository;

import com.loop.loop_backend.TicketAlarm.domain.TicketAlarm;
import com.loop.loop_backend.TicketAlarm.domain.TicketAlarmType;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.MailRecipient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface TicketAlarmRepository extends JpaRepository<TicketAlarm, Long> {

    boolean existsByUser_IdAndConcert_IdAndType(Long userId, Long concertId, TicketAlarmType type);

    void deleteByUser_IdAndConcert_IdAndType(Long userId, Long concertId, TicketAlarmType type);

    // 공연 상세·토글 응답용: 이 공연에서 내가 켠 알림 종류
    @Query("SELECT a.type FROM TicketAlarm a WHERE a.user.id = :userId AND a.concert.id = :concertId")
    List<TicketAlarmType> findTypesByUserIdAndConcertId(@Param("userId") Long userId, @Param("concertId") Long concertId);

    // 스크랩 목록용: 주어진 공연들에서 내가 켠 알림 종류 (목록을 쿼리 한 번으로 확인)
    @Query("SELECT new com.loop.loop_backend.TicketAlarm.repository.ConcertAlarmType(a.concert.id, a.type) " +
            "FROM TicketAlarm a WHERE a.user.id = :userId AND a.concert.id IN :concertIds")
    List<ConcertAlarmType> findTypesByUserIdAndConcertIdIn(@Param("userId") Long userId,
                                                           @Param("concertIds") Collection<Long> concertIds);

    // 예매 알림 발송 대상: 이 공연의 이 유형 알림을 켠 활동 중인 유저 중 전체 예매 알림이 켜져 있고 이메일이 있는 사람
    @Query("SELECT new com.loop.loop_backend.User.repository.MailRecipient(u.email, u.nickname) " +
            "FROM TicketAlarm a JOIN a.user u " +
            "WHERE a.concert.id = :concertId AND a.type = :type AND u.status = :status AND u.email IS NOT NULL " +
            "AND u.concertReminderEmail = true " +
            "ORDER BY u.id")
    List<MailRecipient> findRecipients(@Param("concertId") Long concertId, @Param("type") TicketAlarmType type,
                                       @Param("status") Status status);

    // 회원탈퇴 정리용(UserServiceImpl.withdrawUser) - 탈퇴는 users 행을 지우지 않아 FK cascade가 동작하지 않는다
    void deleteAllByUser(User user);
}