package com.loop.loop_backend.TicketAlarm.service;

import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.domain.TicketVendorInfo;
import com.loop.loop_backend.Concert.domain.ticket.ConcertGeneralSale;
import com.loop.loop_backend.Concert.domain.ticket.ConcertPresale;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Concert.repository.ticket.ConcertGeneralSaleRepository;
import com.loop.loop_backend.Concert.repository.ticket.ConcertPresaleRepository;
import com.loop.loop_backend.TicketAlarm.domain.TicketAlarm;
import com.loop.loop_backend.TicketAlarm.domain.TicketAlarmType;
import com.loop.loop_backend.TicketAlarm.repository.TicketAlarmRepository;
import com.loop.loop_backend.TicketAlarm.service.TicketAlarmNotificationService.Delivery;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.support.ConcertFixtures;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

// 예매 알림 메일 대상 요구사항:
// - 하루 전 메일은 예매 전날 오후 9시에 나간다 - 그 시각 실행에서 "내일 예매가 열리는 일정"이 대상이다.
// - 30분 전 메일은 예매 시작 30분 전에 나간다 - 매분 실행에서 "정확히 30분 뒤(그 1분 안)에 열리는 일정"이 대상이다.
// - 예매 일정 하나당 한 통. 선예매가 두 건이면 두 통이고, 켠 유형(선예매/일반예매)의 일정만 받는다.
// - 알림 설정의 전체 예매 알림을 끄면 공연별 알림을 켜 둬도 받지 않는다. 다시 켜면 켜 둔 공연 알림을 다시 받는다.
// - 알림을 켠 유저 중 활동 중(정지·탈퇴 아님)이고 이메일이 있는 유저만 받는다. 비공개 공연은 보내지 않는다.
@DataJpaTest
class TicketAlarmNotificationServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);
    private static final LocalDateTime TOMORROW_8PM = LocalDateTime.of(2026, 12, 2, 20, 0);

    @Autowired private ConcertRepository concertRepository;
    @Autowired private ConcertPresaleRepository presaleRepository;
    @Autowired private ConcertGeneralSaleRepository generalSaleRepository;
    @Autowired private TicketAlarmRepository ticketAlarmRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager em;

    private TicketAlarmNotificationService service;
    private User me;

    @BeforeEach
    void setUp() {
        service = new TicketAlarmNotificationService(presaleRepository, generalSaleRepository, ticketAlarmRepository);
        me = user("me", "me@loop.com");
    }

    private User user(String nickname, String email) {
        User user = User.builder().authProvider(AuthProvider.KAKAO).providerId(nickname).status(Status.ACTIVE)
                .onboardingCompleted(true).build();
        user.completeOnboarding(nickname, LocalDate.of(2000, 1, 1), Gender.FEMALE);
        if (email != null) user.verifyEmail(email);
        return userRepository.save(user);
    }

    private Concert concert(String title, boolean published) {
        Concert concert = ConcertFixtures.period(Concert.builder().title(title).category(ConcertCategory.STAGE).build(),
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 20));
        concert.changePublished(published, LocalDateTime.now());
        return concertRepository.save(concert);
    }

    private void presale(Concert concert, LocalDateTime opensAt) {
        presaleRepository.save(ConcertPresale.builder().concert(concert).opensAt(opensAt)
                .vendors(List.of(new TicketVendorInfo("NOL", "https://nol.example"))).build());
    }

    private void generalSale(Concert concert, LocalDateTime opensAt) {
        generalSaleRepository.save(ConcertGeneralSale.builder().concert(concert).opensAt(opensAt)
                .vendors(List.of(new TicketVendorInfo("NOL", "https://nol.example"))).build());
    }

    private void alarm(User user, Concert concert, TicketAlarmType type) {
        ticketAlarmRepository.save(TicketAlarm.builder().user(user).concert(concert).type(type).build());
    }

    private List<Delivery> dayBefore() {
        em.flush();
        em.clear();
        return service.dayBeforeTargets(TODAY);
    }

    private List<Delivery> soon(LocalDateTime now) {
        em.flush();
        em.clear();
        return service.soonTargets(now);
    }

    // ---------- 하루 전 ----------

    @Test
    void 하루_전_메일은_내일_예매가_열리는_일정만_대상이다() {
        Concert tomorrowStart = concert("내일 0시", true);
        Concert tomorrowEnd = concert("내일 23시59분", true);
        Concert today = concert("오늘", true);
        Concert dayAfter = concert("모레", true);
        presale(tomorrowStart, LocalDateTime.of(2026, 12, 2, 0, 0));
        presale(tomorrowEnd, LocalDateTime.of(2026, 12, 2, 23, 59));
        presale(today, LocalDateTime.of(2026, 12, 1, 22, 0));
        presale(dayAfter, LocalDateTime.of(2026, 12, 3, 0, 0));
        for (Concert c : List.of(tomorrowStart, tomorrowEnd, today, dayAfter)) alarm(me, c, TicketAlarmType.PRESALE);

        assertThat(dayBefore()).extracting(d -> d.mail().concertTitle())
                .containsExactly("내일 0시", "내일 23시59분");
    }

    @Test
    void 메일에는_공연과_예매_유형_예매_시각이_담긴다() {
        Concert concert = concert("YUURI LIVE", true);
        presale(concert, TOMORROW_8PM);
        alarm(me, concert, TicketAlarmType.PRESALE);

        List<Delivery> deliveries = dayBefore();

        assertThat(deliveries).singleElement().satisfies(d -> {
            assertThat(d.email()).isEqualTo("me@loop.com");
            assertThat(d.nickname()).isEqualTo("me");
            assertThat(d.mail().concertId()).isEqualTo(concert.getId());
            assertThat(d.mail().saleTypeName()).isEqualTo("선예매");
            assertThat(d.mail().opensAt()).isEqualTo("12월 2일 (수) 오후 8:00");
        });
    }

    // ---------- 30분 전 ----------

    @Test
    void 삼십분_전_메일은_정확히_30분_뒤에_예매가_열리는_일정만_대상이다() {
        Concert at30 = concert("30분 뒤", true);
        Concert at31 = concert("31분 뒤", true);
        Concert at29 = concert("29분 뒤", true);
        presale(at30, TOMORROW_8PM);
        presale(at31, TOMORROW_8PM.plusMinutes(1));
        presale(at29, TOMORROW_8PM.minusMinutes(1));
        for (Concert c : List.of(at30, at31, at29)) alarm(me, c, TicketAlarmType.PRESALE);

        // 스케줄러가 몇 초 늦게 돌아도 같은 분으로 본다
        assertThat(soon(TOMORROW_8PM.minusMinutes(30).plusSeconds(5)))
                .extracting(d -> d.mail().concertTitle()).containsExactly("30분 뒤");
    }

    // ---------- 일정·유형 ----------

    @Test
    void 예매_일정마다_한_통이고_켠_유형의_일정만_받는다() {
        Concert concert = concert("YUURI LIVE", true);
        presale(concert, TOMORROW_8PM);
        presale(concert, TOMORROW_8PM.plusHours(1));
        generalSale(concert, TOMORROW_8PM);
        alarm(me, concert, TicketAlarmType.PRESALE);

        assertThat(dayBefore()).extracting(d -> d.mail().saleTypeName(), d -> d.mail().opensTime())
                .containsExactly(tuple("선예매", "오후 8:00"), tuple("선예매", "오후 9:00"));
    }

    @Test
    void 선예매와_일반예매를_모두_켰으면_각각_받는다() {
        Concert concert = concert("YUURI LIVE", true);
        presale(concert, TOMORROW_8PM);
        generalSale(concert, TOMORROW_8PM.plusHours(2));
        alarm(me, concert, TicketAlarmType.PRESALE);
        alarm(me, concert, TicketAlarmType.GENERAL_SALE);

        assertThat(dayBefore()).extracting(d -> d.mail().saleTypeName())
                .containsExactlyInAnyOrder("선예매", "일반예매");
    }

    // ---------- 받는 사람 ----------

    @Test
    void 알림을_켠_유저만_받는다() {
        Concert concert = concert("YUURI LIVE", true);
        presale(concert, TOMORROW_8PM);
        user("other", "other@loop.com"); // 알림을 켜지 않음
        alarm(me, concert, TicketAlarmType.PRESALE);

        assertThat(dayBefore()).extracting(Delivery::email).containsExactly("me@loop.com");
    }

    @Test
    void 이메일이_없거나_정지된_유저는_받지_않는다() {
        Concert concert = concert("YUURI LIVE", true);
        presale(concert, TOMORROW_8PM);
        User noEmail = user("none", null);
        User suspended = user("ban", "ban@loop.com");
        suspended.suspend(LocalDateTime.of(2026, 12, 31, 0, 0));
        alarm(me, concert, TicketAlarmType.PRESALE);
        alarm(noEmail, concert, TicketAlarmType.PRESALE);
        alarm(suspended, concert, TicketAlarmType.PRESALE);

        assertThat(dayBefore()).extracting(Delivery::email).containsExactly("me@loop.com");
    }

    @Test
    void 전체_예매_알림을_끄면_공연별_알림을_켜_뒀어도_받지_않는다() {
        Concert concert = concert("YUURI LIVE", true);
        presale(concert, TOMORROW_8PM);
        User off = user("off", "off@loop.com");
        off.updateNotificationSettings(false, null, null, null);
        alarm(me, concert, TicketAlarmType.PRESALE);
        alarm(off, concert, TicketAlarmType.PRESALE);

        assertThat(dayBefore()).extracting(Delivery::email).containsExactly("me@loop.com");
    }

    @Test
    void 전체_예매_알림을_다시_켜면_켜_둔_공연_알림을_다시_받는다() {
        Concert concert = concert("YUURI LIVE", true);
        presale(concert, TOMORROW_8PM);
        alarm(me, concert, TicketAlarmType.PRESALE);
        me.updateNotificationSettings(false, null, null, null);
        assertThat(dayBefore()).isEmpty();

        User reloaded = userRepository.findById(me.getId()).orElseThrow();
        reloaded.updateNotificationSettings(true, null, null, null);

        assertThat(dayBefore()).extracting(Delivery::email).containsExactly("me@loop.com");
    }

    @Test
    void 비공개_공연은_알림을_켜_뒀어도_보내지_않는다() {
        Concert hidden = concert("비공개", false);
        presale(hidden, TOMORROW_8PM);
        alarm(me, hidden, TicketAlarmType.PRESALE);

        assertThat(dayBefore()).isEmpty();
        assertThat(soon(TOMORROW_8PM.minusMinutes(30))).isEmpty();
    }
}
