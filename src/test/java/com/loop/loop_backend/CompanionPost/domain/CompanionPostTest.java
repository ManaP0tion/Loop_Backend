package com.loop.loop_backend.CompanionPost.domain;

import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.support.ConcertFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CompanionPostTest {

    /** 날짜마다 일정이 있는 공연(날짜순 DAY1, DAY2...)에서 day번째 일정을 관람일로 고른 글 */
    private CompanionPost postFor(int day, LocalDate... dates) {
        Concert concert = concertOn(dates);
        return CompanionPost.builder()
                .concert(concert)
                .schedule(ConcertFixtures.day(concert, day))
                .activities(Set.of(CompanionActivity.MEAL))
                .build();
    }

    private Concert concertOn(LocalDate... dates) {
        Concert concert = Concert.builder()
                .title("테스트 콘서트")
                .category(ConcertCategory.STAGE)
                .build();
        ReflectionTestUtils.setField(concert, "id", 1L);
        return ConcertFixtures.withScheduleIds(ConcertFixtures.scheduled(concert, dates));
    }

    @Test
    void 관람일_다음날_오전_9시59분에는_아직_만료되지_않는다() {
        LocalDate watchDate = LocalDate.of(2026, 7, 20);
        CompanionPost post = postFor(1, watchDate);

        boolean expired = post.isExpired(watchDate.plusDays(1).atTime(9, 59));

        assertThat(expired).isFalse();
    }

    @Test
    void 관람일_다음날_오전_10시_정각에_만료된다() {
        LocalDate watchDate = LocalDate.of(2026, 7, 20);
        CompanionPost post = postFor(1, watchDate);

        boolean expired = post.isExpired(watchDate.plusDays(1).atTime(10, 0));

        assertThat(expired).isTrue();
    }

    @Test
    void 관람일_당일_늦은_시각에도_아직_만료되지_않는다() {
        LocalDate watchDate = LocalDate.of(2026, 7, 20);
        CompanionPost post = postFor(1, watchDate);

        boolean expired = post.isExpired(watchDate.atTime(23, 59));

        assertThat(expired).isFalse();
    }

    @Test
    void 관람일은_고른_일정의_날짜이고_이어지지_않은_공연도_그_날짜로_만료된다() {
        // 7/20, 7/25 공연의 DAY2 → 관람일 7/25 (시작일 + 1일인 7/21이 아니다)
        CompanionPost post = postFor(2, LocalDate.of(2026, 7, 20), LocalDate.of(2026, 7, 25));

        assertThat(post.getWatchDate()).isEqualTo(LocalDate.of(2026, 7, 25));
        assertThat(post.isExpired(LocalDate.of(2026, 7, 26).atTime(9, 59))).isFalse();
        assertThat(post.isExpired(LocalDate.of(2026, 7, 26).atTime(10, 0))).isTrue();
    }

    @Test
    void 관람_DAY는_일정_날짜순으로_계산하고_DAY5_이상도_같은_형식이다() {
        CompanionPost day5 = postFor(5, LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 3), LocalDate.of(2026, 7, 5),
                LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 12));

        assertThat(day5.getWatchDay()).isEqualTo("DAY5");
    }

    @Test
    void 가운데_날짜가_추가되면_DAY_표시만_밀리고_관람일은_그대로다() {
        Concert concert = concertOn(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 8));
        CompanionPost post = CompanionPost.builder().concert(concert).schedule(ConcertFixtures.day(concert, 2))
                .activities(Set.of(CompanionActivity.MEAL)).build();
        assertThat(post.getWatchDay()).isEqualTo("DAY2");

        // 12/6 추가: 기존 12/8 일정은 그대로(같은 객체·같은 id)이고 DAY만 3으로 밀린다(요청서 4-4)
        concert.replaceSchedules(List.of(new ConcertSchedule.Slot(LocalDate.of(2026, 12, 5), null),
                new ConcertSchedule.Slot(LocalDate.of(2026, 12, 6), null),
                new ConcertSchedule.Slot(LocalDate.of(2026, 12, 8), null)));

        assertThat(post.getWatchDate()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(post.getWatchDay()).isEqualTo("DAY3");
    }

    @Test
    void 다른_공연의_일정으로는_만들_수_없다() {
        Concert mine = concertOn(LocalDate.of(2026, 7, 20));
        Concert other = Concert.builder().title("다른 공연").category(ConcertCategory.STAGE).build();
        ReflectionTestUtils.setField(other, "id", 2L);
        ConcertFixtures.withScheduleIds(ConcertFixtures.scheduled(other, LocalDate.of(2026, 7, 20)));

        assertThatThrownBy(() -> CompanionPost.builder().concert(mine).schedule(ConcertFixtures.day(other, 1))
                .activities(Set.of(CompanionActivity.MEAL)).build())
                .isInstanceOf(IllegalArgumentException.class);
    }
}
