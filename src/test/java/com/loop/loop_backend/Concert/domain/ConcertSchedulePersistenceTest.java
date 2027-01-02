package com.loop.loop_backend.Concert.domain;

import com.loop.loop_backend.Concert.repository.ConcertRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

// 공연 일정 저장 요구사항(일정 구조 리팩토링 4-1, 4-2, 4-6):
// - 공연 일정마다 고유 ID가 있고, 같은 날짜의 일정은 시각이 바뀌어도 같은 ID로 남는다(라인업·동행글이 이 ID를 가리킨다).
// - 빠진 날짜의 일정만 지워지고 새 날짜는 새 일정이 된다. 날짜를 "바꾸면" 기존 일정이 지워지고 새 일정이 생긴다.
// - 같은 공연 안에서 날짜는 겹칠 수 없다(DB 제약). 다른 공연은 같은 날짜를 가질 수 있다.
// - 시작일·종료일은 저장된 일정의 첫날·마지막 날과 같다.
@DataJpaTest
class ConcertSchedulePersistenceTest {

    private static final LocalDate DEC_5 = LocalDate.of(2026, 12, 5);
    private static final LocalDate DEC_6 = LocalDate.of(2026, 12, 6);
    private static final LocalDate DEC_12 = LocalDate.of(2026, 12, 12);

    @Autowired private ConcertRepository concertRepository;
    @Autowired private EntityManager em;

    private static ConcertSchedule.Slot slot(LocalDate date, LocalTime startTime) {
        return new ConcertSchedule.Slot(date, startTime);
    }

    private Concert concertWith(ConcertSchedule.Slot... slots) {
        Concert concert = concertRepository.save(Concert.builder()
                .title("YUURI LIVE [서울]").category(ConcertCategory.STAGE).build());
        concert.replaceSchedules(List.of(slots));
        return reload(concert);
    }

    private Concert reload(Concert concert) {
        em.flush();
        em.clear();
        return concertRepository.findById(concert.getId()).orElseThrow();
    }

    private Long idOn(Concert concert, LocalDate date) {
        return concert.getSchedules().stream().filter(s -> s.getDate().equals(date))
                .findFirst().orElseThrow().getId();
    }

    private long rows(Concert concert) {
        return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = :id")
                .setParameter("id", concert.getId()).getSingleResult()).longValue();
    }

    @Test
    void 이어지지_않은_날짜의_일정이_날짜순으로_저장되고_시작일_종료일이_첫날_마지막날이다() {
        Concert found = concertWith(slot(DEC_12, LocalTime.of(17, 0)), slot(DEC_5, null));

        assertThat(found.getSchedules()).extracting(ConcertSchedule::getDate, ConcertSchedule::getStartTime)
                .containsExactly(tuple(DEC_5, null), tuple(DEC_12, LocalTime.of(17, 0)));
        assertThat(found.getSchedules()).extracting(ConcertSchedule::getId).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(found.getStartDate()).isEqualTo(DEC_5);
        assertThat(found.getEndDate()).isEqualTo(DEC_12);
    }

    @Test
    void 같은_날짜의_시각을_바꿔도_일정_ID는_그대로다() {
        Concert concert = concertWith(slot(DEC_5, LocalTime.of(18, 0)), slot(DEC_6, null));
        Long dec5 = idOn(concert, DEC_5);
        Long dec6 = idOn(concert, DEC_6);

        concert.replaceSchedules(List.of(slot(DEC_5, LocalTime.of(17, 0)), slot(DEC_6, LocalTime.of(16, 0))));
        Concert found = reload(concert);

        assertThat(idOn(found, DEC_5)).isEqualTo(dec5);
        assertThat(idOn(found, DEC_6)).isEqualTo(dec6);
        assertThat(found.getSchedules()).extracting(ConcertSchedule::getStartTime)
                .containsExactly(LocalTime.of(17, 0), LocalTime.of(16, 0));
    }

    @Test
    void 날짜를_바꾸면_기존_일정은_지워지고_새_일정이_생기며_남은_날짜의_일정_ID는_그대로다() {
        Concert concert = concertWith(slot(DEC_5, LocalTime.of(18, 0)), slot(DEC_6, null));
        Long dec5 = idOn(concert, DEC_5);
        Long dec6 = idOn(concert, DEC_6);

        concert.replaceSchedules(List.of(slot(DEC_5, LocalTime.of(18, 0)), slot(DEC_12, null))); // 12/6 → 12/12
        Concert found = reload(concert);

        assertThat(found.getSchedules()).extracting(ConcertSchedule::getDate).containsExactly(DEC_5, DEC_12);
        assertThat(idOn(found, DEC_5)).isEqualTo(dec5);
        assertThat(idOn(found, DEC_12)).isNotEqualTo(dec6);
        assertThat(rows(found)).isEqualTo(2);
        assertThat(found.getEndDate()).isEqualTo(DEC_12);
    }

    @Test
    void 일정을_비우면_행이_지워지고_시작일_종료일이_비어_있다() {
        Concert concert = concertWith(slot(DEC_5, null), slot(DEC_6, null));

        concert.replaceSchedules(List.of());
        Concert found = reload(concert);

        assertThat(rows(found)).isZero();
        assertThat(found.getStartDate()).isNull();
        assertThat(found.getEndDate()).isNull();
    }

    @Test
    void 같은_공연에_같은_날짜의_일정은_DB가_거부한다() {
        Concert concert = concertWith(slot(DEC_5, LocalTime.of(18, 0)));

        assertThatThrownBy(() -> em.createNativeQuery(
                        "INSERT INTO concert_schedules (concert_id, show_date) VALUES (:c, :d)")
                .setParameter("c", concert.getId()).setParameter("d", DEC_5).executeUpdate())
                .hasMessageContaining("UQ_CONCERT_SCHEDULE_DATE");
    }

    @Test
    void 다른_공연은_같은_날짜의_일정을_가질_수_있다() {
        Concert seoul = concertWith(slot(DEC_5, LocalTime.of(18, 0)));
        Concert busan = concertWith(slot(DEC_5, LocalTime.of(18, 0)));

        assertThat(rows(seoul)).isEqualTo(1);
        assertThat(rows(busan)).isEqualTo(1);
    }
}
