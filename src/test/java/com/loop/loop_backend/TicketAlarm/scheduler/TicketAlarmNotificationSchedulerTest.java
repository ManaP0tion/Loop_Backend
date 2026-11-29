package com.loop.loop_backend.TicketAlarm.scheduler;

import com.loop.loop_backend.Mail.dto.TicketAlarmMail;
import com.loop.loop_backend.Mail.dto.TicketAlarmTiming;
import com.loop.loop_backend.Mail.service.MailService;
import com.loop.loop_backend.TicketAlarm.service.TicketAlarmNotificationService;
import com.loop.loop_backend.TicketAlarm.service.TicketAlarmNotificationService.Delivery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 예매 알림 발송 요구사항:
// - 하루 전 실행은 하루 전 문구(DAY_BEFORE), 30분 전 실행은 30분 전 문구(SOON)로 대상마다 한 통씩 보낸다.
// - 한 명에게 발송이 실패해도 나머지에게는 보낸다.
// - 수신거부 방식이 정해지기 전이라 수신거부 링크는 넣지 않는다.
class TicketAlarmNotificationSchedulerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 2, 19, 30);

    private TicketAlarmNotificationService service;
    private MailService mailService;
    private TicketAlarmNotificationScheduler scheduler;

    private final TicketAlarmMail mail = new TicketAlarmMail(1L, "YUURI LIVE", "선예매",
            "12월 2일 (수) 오후 8:00", "오후 8:00", "2026.12.20", "KSPO DOME", List.of());

    @BeforeEach
    void setUp() {
        service = mock(TicketAlarmNotificationService.class);
        mailService = mock(MailService.class);
        scheduler = new TicketAlarmNotificationScheduler(service, mailService);
    }

    @Test
    void 하루_전_실행은_대상마다_하루_전_문구로_보낸다() {
        when(service.dayBeforeTargets(TODAY)).thenReturn(List.of(
                new Delivery("a@loop.com", "에이", mail), new Delivery("b@loop.com", "비", mail)));

        scheduler.notifyDayBefore(TODAY);

        verify(mailService).sendTicketAlarmNotification("a@loop.com", "에이", mail, TicketAlarmTiming.DAY_BEFORE, null);
        verify(mailService).sendTicketAlarmNotification("b@loop.com", "비", mail, TicketAlarmTiming.DAY_BEFORE, null);
    }

    @Test
    void 삼십분_전_실행은_30분_전_문구로_보낸다() {
        when(service.soonTargets(NOW)).thenReturn(List.of(new Delivery("a@loop.com", "에이", mail)));

        scheduler.notifySoon(NOW);

        verify(mailService).sendTicketAlarmNotification("a@loop.com", "에이", mail, TicketAlarmTiming.SOON, null);
    }

    @Test
    void 대상이_없으면_보내지_않는다() {
        when(service.soonTargets(NOW)).thenReturn(List.of());

        scheduler.notifySoon(NOW);

        verify(mailService, never()).sendTicketAlarmNotification(any(), any(), any(), any(), any());
    }

    @Test
    void 한_명에게_실패해도_나머지에게는_보낸다() {
        when(service.dayBeforeTargets(TODAY)).thenReturn(List.of(
                new Delivery("a@loop.com", "에이", mail), new Delivery("b@loop.com", "비", mail)));
        doThrow(new RuntimeException("template error")).when(mailService)
                .sendTicketAlarmNotification("a@loop.com", "에이", mail, TicketAlarmTiming.DAY_BEFORE, null);

        scheduler.notifyDayBefore(TODAY);

        verify(mailService).sendTicketAlarmNotification("b@loop.com", "비", mail, TicketAlarmTiming.DAY_BEFORE, null);
    }
}
