package com.loop.loop_backend.TicketAlarm.scheduler;

import com.loop.loop_backend.Mail.dto.TicketAlarmTiming;
import com.loop.loop_backend.Mail.service.MailService;
import com.loop.loop_backend.TicketAlarm.service.TicketAlarmNotificationService;
import com.loop.loop_backend.TicketAlarm.service.TicketAlarmNotificationService.Delivery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 예매 알림 메일: 예매 하루 전 오후 9시, 예매 시작 30분 전. 예매 일시는 관리자가 한국 시각으로 넣으므로 KST로 비교한다.
 * 대상 선정은 서비스 트랜잭션에서 끝내고 메일은 그 뒤 여기서 보낸다(발송 동안 DB 연결을 잡지 않는다).
 * ponytail: 스케줄러 스레드가 하나라 09:00 KOPIS 싱크처럼 긴 작업이 도는 동안의 매분 실행은 건너뛴다 -
 * 그 사이 30분 전 시점이 지나가는 일정(09:30 직후 오픈)은 메일이 누락된다. 스레드 분리는 별도 작업
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TicketAlarmNotificationScheduler {

    private static final ZoneId ZONE_KST = ZoneId.of("Asia/Seoul");

    private final TicketAlarmNotificationService ticketAlarmNotificationService;
    private final MailService mailService;

    @Scheduled(cron = "0 0 21 * * *", zone = "Asia/Seoul")
    public void notifyDayBefore() {
        notifyDayBefore(LocalDate.now(ZONE_KST));
    }

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    public void notifySoon() {
        notifySoon(LocalDateTime.now(ZONE_KST));
    }

    void notifyDayBefore(LocalDate today) {
        send(ticketAlarmNotificationService.dayBeforeTargets(today), TicketAlarmTiming.DAY_BEFORE);
    }

    void notifySoon(LocalDateTime now) {
        send(ticketAlarmNotificationService.soonTargets(now), TicketAlarmTiming.SOON);
    }

    private void send(List<Delivery> deliveries, TicketAlarmTiming timing) {
        if (deliveries.isEmpty()) return;
        int failed = 0;
        for (Delivery d : deliveries) {
            // 템플릿 오류 등으로 한 명이 막혀도 나머지는 보낸다. 수신거부 링크는 방식이 정해질 때까지 넣지 않는다(null)
            try {
                mailService.sendTicketAlarmNotification(d.email(), d.nickname(), d.mail(), timing, null);
            } catch (Exception e) {
                failed++;
                log.error("예매 알림 메일 발송 실패 (timing={}, concertId={}, to={})", timing, d.mail().concertId(), d.email(), e);
            }
        }
        log.info("예매 알림 발송 완료 (timing={}, mails={}, failed={})", timing, deliveries.size(), failed);
    }
}
