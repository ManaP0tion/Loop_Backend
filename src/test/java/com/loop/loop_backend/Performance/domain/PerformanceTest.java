package com.loop.loop_backend.Performance.domain;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 출연 정보 규칙:
// - 단독 공연 출연 정보는 DAY 1·헤드라이너로 만들어지고 항상 셋리스트 대상이다. 페스티벌에는 만들 수 없다.
// - 페스티벌 라인업은 헤드라이너(자동 포함)이거나 관리자가 셋리 투표를 켠 아티스트가 셋리스트 대상이다.
//   헤드라이너는 셋리 투표를 끌 수 없고, 셋리 투표는 페스티벌에서만 정한다.
// - 예상 곡 수는 1 이상, null이면 비운다.
// - 예상 곡 수 기본값은 만들 때 저장한다: 내한(단독) 공연 5곡, 페스티벌은 셋리 투표 대상이 될 때(헤드라이너 지정·셋리 투표 켜기) 비어 있으면 20곡.
class PerformanceTest {

    private static final Artist YUURI = Artist.builder().name("Yuuri").build();

    private static Concert solo() {
        return Concert.builder().title("YUURI LIVE").category(ConcertCategory.STAGE).artist(YUURI).build();
    }

    private static Concert festival() {
        return Concert.builder().title("SUMMER SONIC").category(ConcertCategory.FESTIVAL)
                .startDate(LocalDate.of(2026, 11, 20)).endDate(LocalDate.of(2026, 11, 21)).build();
    }

    @Test
    @DisplayName("단독 공연 출연 정보는 DAY 1 헤드라이너로 만들어지고 셋리스트 대상이다")
    void solo_WhenSoloConcert_CreatesDayOneHeadlinerAsSetlistTarget() {
        // when
        Performance performance = Performance.solo(solo(), YUURI);

        // then
        assertThat(performance.getDays()).containsExactly(1);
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
        Performance lineup = Performance.builder().concert(festival()).artist(YUURI).day(2).displayOrder(1).build();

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
        Performance lineup = Performance.builder().concert(festival()).artist(YUURI).day(1).displayOrder(1).build();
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
        Performance lineup = Performance.builder().concert(festival()).artist(YUURI).day(1).displayOrder(1).build();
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
        Performance lineup = Performance.builder().concert(festival()).artist(YUURI).day(1).displayOrder(1).build();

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
        Performance empty = Performance.builder().concert(festival()).artist(YUURI).day(1).displayOrder(1).build();
        Performance set = Performance.builder().concert(festival()).artist(YUURI).day(1).displayOrder(2).build();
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
        Performance lineup = Performance.builder().concert(festival()).artist(YUURI).day(1).displayOrder(1).build();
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
}
