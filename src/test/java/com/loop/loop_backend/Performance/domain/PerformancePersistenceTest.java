package com.loop.loop_backend.Performance.domain;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.support.ConcertFixtures;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 출연 정보(라인업, AD-04) 저장 규칙:
// - 페스티벌 라인업은 페스티벌에만. 출연일은 그 공연의 일정(performance_schedules)이고, 일정이 없으면(날짜 미정) 만들 수 없다.
// - 공연당 아티스트 1건. 여러 날 출연은 출연 일정 여러 개로 둔다.
// - 목록은 노출 순서대로, 출연 일정도 함께 읽힌다. DAY 번호는 일정 날짜순으로 계산한다.
// - 출연 중인 일정은 DB가 지우지 못하게 막는다(FK RESTRICT). 출연 정보가 지워지면(아티스트 삭제 연쇄 포함) 연결도 지워지고 일정은 남는다.
@DataJpaTest
class PerformancePersistenceTest {

    private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);
    private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);
    private static final LocalDate NOV_22 = LocalDate.of(2026, 11, 22);

    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private ConcertRepository concertRepository;
    @Autowired private ArtistRepository artistRepository;
    @Autowired private EntityManager em;

    private Concert festival;   // 3일 페스티벌(11/20, 11/21, 11/22)
    private Artist yoasobi;
    private Artist yuuri;

    @BeforeEach
    void setUp() {
        festival = concertRepository.save(ConcertFixtures.scheduled(Concert.builder()
                .title("SUMMER SONIC")
                .category(ConcertCategory.FESTIVAL)
                .build(), NOV_20, NOV_21, NOV_22));
        yoasobi = artistRepository.save(Artist.builder().name("YOASOBI").build());
        yuuri = artistRepository.save(Artist.builder().name("Yuuri").build());
    }

    private ConcertSchedule day(int day) {
        return ConcertFixtures.day(festival, day);
    }

    private Performance add(Artist artist, int day) {
        return performanceRepository.save(Performance.builder()
                .concert(festival).artist(artist).schedule(day(day))
                .displayOrder(performanceRepository.findMaxDisplayOrder(festival.getId()) + 1)
                .build());
    }

    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    private long rows(String sql) {
        return ((Number) em.createNativeQuery(sql).getSingleResult()).longValue();
    }

    @Test
    @DisplayName("페스티벌이 아니면 라인업 항목을 만들 수 없다")
    void build_WhenNotFestival_ThrowsInvalidInput() {
        // given
        Concert solo = concertRepository.save(ConcertFixtures.scheduled(Concert.builder()
                .title("YUURI LIVE").category(ConcertCategory.STAGE).build(), NOV_20));

        // when & then
        assertThatThrownBy(() -> Performance.builder().concert(solo).artist(yuuri)
                .schedule(ConcertFixtures.day(solo, 1)).displayOrder(1).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("다른 공연의 일정으로는 출연일을 정할 수 없다 - 날짜 미정 공연에는 고를 일정이 없다")
    void build_WithOtherConcertSchedule_ThrowsInvalidInput() {
        // given
        Concert other = concertRepository.save(ConcertFixtures.scheduled(Concert.builder()
                .title("다른 페스티벌").category(ConcertCategory.FESTIVAL).build(), NOV_20));
        Concert undated = concertRepository.save(Concert.builder()
                .title("미정 페스티벌").category(ConcertCategory.FESTIVAL).build());

        // when & then
        assertThatThrownBy(() -> Performance.builder().concert(festival).artist(yuuri)
                .schedule(ConcertFixtures.day(other, 1)).displayOrder(1).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Performance.builder().concert(undated).artist(yuuri)
                .schedule(ConcertFixtures.day(other, 1)).displayOrder(1).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("같은 공연에 같은 아티스트는 한 건만 저장된다")
    void save_WhenSameConcertAndArtist_ViolatesUniqueConstraint() {
        // given
        add(yuuri, 1);
        flushAndClear();
        festival = concertRepository.findById(festival.getId()).orElseThrow();

        // when & then
        assertThatThrownBy(() -> {
            add(yuuri, 2);
            em.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("여러 날 출연은 출연 일정으로 저장되고 DAY 번호와 날짜로 읽힌다")
    void addSchedule_StoresAndReadsBack() {
        // given
        Performance performance = add(yuuri, 3);

        // when
        performance.addSchedule(day(1));
        flushAndClear();

        // then
        Performance loaded = performanceRepository.findByConcertIdAndArtistId(festival.getId(), yuuri.getId()).orElseThrow();
        assertThat(loaded.dayNumbers()).containsExactly(1, 3);
        assertThat(loaded.showDates()).containsExactly(NOV_20, NOV_22);
        assertThat(loaded.hasSchedule(day(3).getId())).isTrue();
        assertThat(loaded.hasSchedule(day(2).getId())).isFalse();
    }

    @Test
    @DisplayName("출연 일정을 통째로 바꾸고, 빈 목록은 거절한다")
    void replaceSchedules_ReplacesWholeSetAndRejectsEmpty() {
        // given
        Performance performance = add(yuuri, 1);

        // when
        performance.replaceSchedules(List.of(day(3), day(2)));
        flushAndClear();

        // then
        Performance loaded = performanceRepository.findById(performance.getId()).orElseThrow();
        assertThat(loaded.dayNumbers()).containsExactly(2, 3);
        assertThatThrownBy(() -> loaded.replaceSchedules(List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("목록은 노출 순서대로 출연 일정과 함께 나오고 새 항목은 맨 뒤다")
    void findByConcertIdOrderByDisplayOrderAsc_ReturnsInDisplayOrderWithSchedules() {
        // given
        Performance first = add(yoasobi, 2);
        Performance second = add(yuuri, 1);
        second.addSchedule(day(3));
        first.swapOrderWith(second);
        flushAndClear();

        // when
        List<Performance> list = performanceRepository.findByConcertIdOrderByDisplayOrderAsc(festival.getId());

        // then
        assertThat(list).extracting(l -> l.getArtist().getName()).containsExactly("Yuuri", "YOASOBI");
        assertThat(list.get(0).dayNumbers()).containsExactly(1, 3);
        assertThat(performanceRepository.findMaxDisplayOrder(festival.getId())).isEqualTo(2);
    }

    @Test
    @DisplayName("동행 무대 검증 쿼리는 이 공연 소속이면서 그 일정에 출연하는 항목만 센다")
    void countByIdInAndConcertIdAndScheduleId_CountsOnlyPerformancesOnThatSchedule() {
        // given
        Performance yuuriDays = add(yuuri, 1);
        yuuriDays.addSchedule(day(2));
        Performance yoasobiDay3 = add(yoasobi, 3);
        flushAndClear();

        // when & then
        List<Long> ids = List.of(yuuriDays.getId(), yoasobiDay3.getId());
        assertThat(performanceRepository.countByIdInAndConcertIdAndScheduleId(ids, festival.getId(), day(2).getId())).isEqualTo(1);
        assertThat(performanceRepository.countByIdInAndConcertIdAndScheduleId(ids, festival.getId(), day(3).getId())).isEqualTo(1);
        assertThat(performanceRepository.countByIdInAndConcertIdAndScheduleId(
                List.of(yuuriDays.getId()), festival.getId(), day(1).getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("일정 삭제 보호 쿼리는 그 일정에 출연하는 라인업이 있는지 본다")
    void existsByScheduleIdIn_TrueOnlyForScheduledDays() {
        // given
        add(yuuri, 1);
        flushAndClear();

        // when & then
        assertThat(performanceRepository.existsByScheduleIdIn(List.of(day(1).getId()))).isTrue();
        assertThat(performanceRepository.existsByScheduleIdIn(List.of(day(2).getId(), day(3).getId()))).isFalse();
    }

    @Test
    @DisplayName("출연 중인 일정은 DB가 지우지 못하게 막는다")
    void deleteReferencedSchedule_RejectedByForeignKey() {
        // given
        add(yuuri, 1);
        flushAndClear();

        // when & then
        assertThatThrownBy(() -> em.createNativeQuery("DELETE FROM concert_schedules WHERE id = :id")
                .setParameter("id", day(1).getId()).executeUpdate())
                .hasMessageContaining(Performance.FK_SCHEDULE.toUpperCase());
    }

    @Test
    @DisplayName("아티스트가 지워지면 그 아티스트의 출연 정보와 출연 일정 연결만 지워지고 공연·일정은 남는다")
    void deleteArtist_CascadesToPerformanceAndLinksOnly() {
        // given
        add(yoasobi, 1);
        add(yuuri, 1).addSchedule(day(2));
        flushAndClear();

        // when - 아티스트 삭제는 DB가 출연 정보를 직접 지운다(ON DELETE CASCADE) - JPA를 거치지 않는 경로를 그대로 재현
        em.createNativeQuery("DELETE FROM artists WHERE id = :id").setParameter("id", yuuri.getId()).executeUpdate();

        // then
        assertThat(performanceRepository.findByConcertIdOrderByDisplayOrderAsc(festival.getId()))
                .extracting(p -> p.getArtist().getName()).containsExactly("YOASOBI");
        assertThat(rows("SELECT COUNT(*) FROM performance_schedules")).isEqualTo(1);
        assertThat(rows("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = " + festival.getId())).isEqualTo(3);
    }
}
