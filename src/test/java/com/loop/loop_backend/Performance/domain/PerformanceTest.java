package com.loop.loop_backend.Performance.domain;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.support.ConcertFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 출연 정보 규칙:
// - 단독 공연 출연 정보는 헤드라이너로 만들어지고 항상 셋리스트 대상이다. 출연 일정에는 연결하지 않는다(공연 일정 전체가 출연일). 페스티벌에는 만들 수 없다.
// - 페스티벌 라인업의 출연일은 같은 공연의 일정이다. 다른 공연의 일정은 넣을 수 없고, 비울 수 없다.
//   DAY 번호는 일정 날짜순으로 계산하는 표시값이라, 가운데 날짜가 추가되면 DAY만 밀리고 출연 날짜는 그대로다.
// - 페스티벌 라인업은 헤드라이너(자동 포함)이거나 관리자가 셋리 투표를 켠 아티스트가 셋리스트 대상이다.
//   헤드라이너는 셋리 투표를 끌 수 없고, 셋리 투표는 페스티벌에서만 정한다.
// - 예상 곡 수는 1 이상, null이면 비운다.
// - 예상 곡 수 기본값은 만들 때 저장한다: 내한(단독) 공연 5곡, 페스티벌은 셋리 투표 대상이 될 때(헤드라이너 지정·셋리 투표 켜기) 비어 있으면 20곡.
class PerformanceTest {

    private static final Artist YUURI = Artist.builder().name("Yuuri").build();

    private static Concert solo() {
        return Concert.builder().title("YUURI LIVE").category(ConcertCategory.STAGE).artist(YUURI).build();
    }

    private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);
    private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

    /** 11/20, 11/21 이틀짜리 페스티벌(DAY1, DAY2) */
    private static Concert festival() {
        return festivalOn(1L, NOV_20, NOV_21);
    }

    private static Concert festivalOn(long id, LocalDate... dates) {
        Concert concert = Concert.builder().title("SUMMER SONIC").category(ConcertCategory.FESTIVAL).build();
        ReflectionTestUtils.setField(concert, "id", id);
        return ConcertFixtures.withScheduleIds(ConcertFixtures.scheduled(concert, dates));
    }

    /** concert의 DAY day에 나오는 YUURI 라인업 */
    private static Performance.PerformanceBuilder lineupOn(Concert concert, int day) {
        return Performance.builder().concert(concert).artist(YUURI).schedule(ConcertFixtures.day(concert, day));
    }

    @Test
    @DisplayName("단독 공연 출연 정보는 출연 일정 연결 없이 헤드라이너로 만들어지고 셋리스트 대상이다")
    void solo_WhenSoloConcert_CreatesHeadlinerWithoutSchedulesAsSetlistTarget() {
        // when
        Performance performance = Performance.solo(solo(), YUURI);

        // then
        assertThat(performance.getSchedules()).isEmpty();
        assertThat(performance.dayNumbers()).isEmpty();
        assertThat(performance.isHeadliner()).isTrue();
        assertThat(performance.isSetlistTarget()).isTrue();
    }

    @Test
    @DisplayName("페스티벌에는 단독 공연 출연 정보를 만들 수 없다")
    void solo_WhenFestival_ThrowsInvalidInput() {
        // when & then
        assertThatThrownBy(() -> Performance.solo(festival(), YUURI)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("페스티벌 라인업은 헤드라이너면 셋리스트 대상이다")
    void isSetlistTarget_WhenFestivalHeadliner_True() {
        // given
        Performance lineup = lineupOn(festival(), 2).displayOrder(1).build();

        // when & then
        assertThat(lineup.isSetlistTarget()).isFalse();
        lineup.changeHeadliner(true);
        assertThat(lineup.isSetlistTarget()).isTrue();
    }

    @Test
    @DisplayName("예상 곡 수는 1 이상이고 null이면 비워진다")
    void changeExpectedSongCount_ValidatesMinimumAndAllowsNull() {
        // given
        Performance performance = Performance.solo(solo(), YUURI);

        // when & then
        assertThatThrownBy(() -> performance.changeExpectedSongCount(0)).isInstanceOf(IllegalArgumentException.class);
        performance.changeExpectedSongCount(15);
        assertThat(performance.getExpectedSongCount()).isEqualTo(15);
        performance.changeExpectedSongCount(null);
        assertThat(performance.getExpectedSongCount()).isNull();
    }

    @Test
    @DisplayName("내한 공연 출연 정보는 예상 곡 수 5곡으로 만들어진다")
    void solo_StartsWithExpectedSongCount5() {
        assertThat(Performance.solo(solo(), YUURI).getExpectedSongCount()).isEqualTo(5);
    }

    @Test
    @DisplayName("페스티벌 라인업은 헤드라이너로 지정할 때 예상 곡 수가 비어 있으면 20곡이 된다")
    void changeHeadliner_WhenEmpty_SetsExpectedSongCount20() {
        // given
        Performance lineup = lineupOn(festival(), 1).displayOrder(1).build();
        assertThat(lineup.getExpectedSongCount()).isNull();

        // when
        lineup.changeHeadliner(true);

        // then
        assertThat(lineup.getExpectedSongCount()).isEqualTo(20);
    }

    @Test
    @DisplayName("예상 곡 수 기본값은 내한 공연 5곡, 페스티벌 20곡이다")
    void defaultSongCount_DependsOnConcertCategory() {
        // given
        Performance lineup = Performance.builder().concert(festival()).artist(YUURI).day(1).displayOrder(1).build();

        // when & then
        assertThat(Performance.solo(solo(), YUURI).defaultSongCount()).isEqualTo(5);
        assertThat(lineup.defaultSongCount()).isEqualTo(20);
    }

    @Test
    @DisplayName("헤드라이너로 지정해도 이미 정한 예상 곡 수는 바꾸지 않는다")
    void changeHeadliner_WhenAlreadySet_KeepsExpectedSongCount() {
        // given
        Performance lineup = lineupOn(festival(), 1).displayOrder(1).build();
        lineup.changeExpectedSongCount(12);

        // when
        lineup.changeHeadliner(true);

        // then
        assertThat(lineup.getExpectedSongCount()).isEqualTo(12);
    }

    @Test
    @DisplayName("페스티벌 라인업은 헤드라이너가 아니어도 셋리 투표를 켜면 셋리스트 대상이고, 끄면 빠진다")
    void isSetlistTarget_WhenSetlistVoteEnabled_True() {
        // given
        Performance lineup = lineupOn(festival(), 1).displayOrder(1).build();

        // when & then
        lineup.changeSetlistVoteEnabled(true);
        assertThat(lineup.isSetlistTarget()).isTrue();
        lineup.changeSetlistVoteEnabled(false);
        assertThat(lineup.isSetlistTarget()).isFalse();
    }

    @Test
    @DisplayName("셋리 투표를 켤 때 예상 곡 수가 비어 있으면 20곡이 되고, 이미 정한 값은 그대로다")
    void changeSetlistVoteEnabled_WhenEnabling_FillsExpectedSongCount20OnlyIfEmpty() {
        // given
        Performance empty = lineupOn(festival(), 1).displayOrder(1).build();
        Performance set = lineupOn(festival(), 1).displayOrder(2).build();
        set.changeExpectedSongCount(12);

        // when
        empty.changeSetlistVoteEnabled(true);
        set.changeSetlistVoteEnabled(true);

        // then
        assertThat(empty.getExpectedSongCount()).isEqualTo(20);
        assertThat(set.getExpectedSongCount()).isEqualTo(12);
    }

    @Test
    @DisplayName("헤드라이너는 항상 셋리 투표 대상이라 셋리 투표를 끌 수 없다")
    void changeSetlistVoteEnabled_WhenDisablingHeadliner_ThrowsInvalidInput() {
        // given
        Performance lineup = lineupOn(festival(), 1).displayOrder(1).build();
        lineup.changeHeadliner(true);

        // when & then
        assertThatThrownBy(() -> lineup.changeSetlistVoteEnabled(false)).isInstanceOf(IllegalArgumentException.class);
        assertThat(lineup.isSetlistTarget()).isTrue();
    }

    @Test
    @DisplayName("단독 공연 출연 정보에는 셋리 투표를 정할 수 없다(항상 대상)")
    void changeSetlistVoteEnabled_WhenSoloConcert_ThrowsInvalidInput() {
        // given
        Performance performance = Performance.solo(solo(), YUURI);

        // when & then
        assertThatThrownBy(() -> performance.changeSetlistVoteEnabled(true)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- 출연 일정 ----------

    @Test
    @DisplayName("라인업의 출연일은 같은 공연의 일정만 되고 비울 수 없다")
    void schedules_OnlyOwnConcertAndNotEmpty() {
        Concert festival = festival();
        Concert other = festivalOn(2L, NOV_20);
        Performance lineup = lineupOn(festival, 1).displayOrder(1).build();

        assertThatThrownBy(() -> Performance.builder().concert(festival).artist(YUURI)
                .schedule(ConcertFixtures.day(other, 1)).displayOrder(2).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lineup.addSchedule(ConcertFixtures.day(other, 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lineup.replaceSchedules(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(lineup.showDates()).containsExactly(NOV_20);
    }

    @Test
    @DisplayName("단독 공연 출연 정보에는 출연 일정을 넣을 수 없다")
    void schedules_SoloConcert_Rejected() {
        Concert solo = solo();
        ReflectionTestUtils.setField(solo, "id", 3L);
        ConcertFixtures.withScheduleIds(ConcertFixtures.scheduled(solo, NOV_20));
        Performance performance = Performance.solo(solo, YUURI);

        assertThatThrownBy(() -> performance.addSchedule(ConcertFixtures.day(solo, 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("가운데 날짜가 추가되면 DAY 번호만 밀리고 출연 날짜는 그대로다")
    void dayNumbers_ShiftWhenMiddleDateAdded_DatesStay() {
        // 12/5(DAY1), 12/8(DAY2)에 12/8 출연
        Concert festival = festivalOn(4L, LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 8));
        Performance lineup = lineupOn(festival, 2).displayOrder(1).build();
        assertThat(lineup.dayNumbers()).containsExactly(2);

        // 12/6 추가 → 12/8은 DAY3. 12/8 일정은 같은 객체(같은 id)로 남는다
        festival.replaceSchedules(List.of(new ConcertSchedule.Slot(LocalDate.of(2026, 12, 5), null),
                new ConcertSchedule.Slot(LocalDate.of(2026, 12, 6), null),
                new ConcertSchedule.Slot(LocalDate.of(2026, 12, 8), null)));

        assertThat(lineup.dayNumbers()).containsExactly(3);
        assertThat(lineup.showDates()).containsExactly(LocalDate.of(2026, 12, 8));
    }

    @Test
    @DisplayName("DAY5 이상에도 출연할 수 있다")
    void schedules_SupportsDayFiveAndBeyond() {
        Concert festival = festivalOn(5L, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 2), LocalDate.of(2026, 8, 8),
                LocalDate.of(2026, 8, 9), LocalDate.of(2026, 8, 15), LocalDate.of(2026, 8, 16));
        Performance lineup = lineupOn(festival, 5).displayOrder(1).build();
        lineup.addSchedule(ConcertFixtures.day(festival, 6));

        assertThat(lineup.dayNumbers()).containsExactly(5, 6);
    }
}
