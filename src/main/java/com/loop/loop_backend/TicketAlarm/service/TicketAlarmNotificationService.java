package com.loop.loop_backend.TicketAlarm.service;

import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.TicketVendorInfo;
import com.loop.loop_backend.Concert.repository.ticket.ConcertGeneralSaleRepository;
import com.loop.loop_backend.Concert.repository.ticket.ConcertPresaleRepository;
import com.loop.loop_backend.Mail.dto.TicketAlarmMail;
import com.loop.loop_backend.TicketAlarm.domain.TicketAlarmType;
import com.loop.loop_backend.TicketAlarm.repository.TicketAlarmRepository;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.repository.MailRecipient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 예매 알림 메일 대상 선정. 예매 일정 하나당 한 통이고, 대상은 알림을 켠 활동 중인 유저(이메일 있음) + 공개 공연이다.
 * 각 일정은 정해진 한 번의 실행(하루 전 21:00, 오픈 30분 전 그 1분)에서만 대상이 되므로 발송 기록 없이도 중복되지 않는다.
 * 대신 그 실행을 놓치면(서버 재시작, 그 시각 이후에 알림을 켬) 그 메일은 나가지 않는다.
 * 메일 내용(TicketAlarmMail)은 지연 로딩이 필요해 이 트랜잭션 안에서 만들고, 발송은 TicketAlarmNotificationScheduler가 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TicketAlarmNotificationService {

    static final long SOON_MINUTES = 30;

    private final ConcertPresaleRepository presaleRepository;
    private final ConcertGeneralSaleRepository generalSaleRepository;
    private final TicketAlarmRepository ticketAlarmRepository;

    public record Delivery(String email, String nickname, TicketAlarmMail mail) {}

    /** 하루 전 메일: 내일 예매가 열리는 일정. today는 KST 날짜 */
    public List<Delivery> dayBeforeTargets(LocalDate today) {
        LocalDate tomorrow = today.plusDays(1);
        return targets(tomorrow.atStartOfDay(), tomorrow.plusDays(1).atStartOfDay());
    }

    /** 30분 전 메일: 지금(분 단위) + 30분에 예매가 열리는 일정. now는 KST */
    public List<Delivery> soonTargets(LocalDateTime now) {
        LocalDateTime from = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(SOON_MINUTES);
        return targets(from, from.plusMinutes(1));
    }

    private List<Delivery> targets(LocalDateTime from, LocalDateTime to) {
        List<Delivery> deliveries = new ArrayList<>();
        presaleRepository.findPublishedOpeningBetween(from, to).forEach(p ->
                collect(deliveries, p.getConcert(), TicketAlarmType.PRESALE, p.getOpensAt(), p.getVendors()));
        generalSaleRepository.findPublishedOpeningBetween(from, to).forEach(s ->
                collect(deliveries, s.getConcert(), TicketAlarmType.GENERAL_SALE, s.getOpensAt(), s.getVendors()));
        return deliveries;
    }

    private void collect(List<Delivery> deliveries, Concert concert, TicketAlarmType type,
                         LocalDateTime opensAt, List<TicketVendorInfo> vendors) {
        List<MailRecipient> recipients = ticketAlarmRepository.findRecipients(concert.getId(), type, Status.ACTIVE);
        if (recipients.isEmpty()) return;
        TicketAlarmMail mail = TicketAlarmMail.of(concert, type, opensAt, vendors);
        recipients.forEach(r -> deliveries.add(new Delivery(r.email(), r.nickname(), mail)));
    }
}
