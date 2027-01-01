package com.loop.loop_backend.Concert.domain;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Venue.domain.Venue;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

// 공연 관리자 수정 규칙(AD-01):
// - 새로 고를 수 있는 유형은 내한·페스티벌뿐. 페스티벌로 바꾸면 아티스트·예상 곡 수를 비운다. 페스티벌에는 둘 다 둘 수 없다.
// - 공연 일정은 날짜별로 받고, 받은 순서와 상관없이 바로 날짜순이 된다(저장·재조회 전에도). 같은 날짜가 두 번이거나 날짜가 비면 거절.
// - 시작일·종료일은 일정의 첫날·마지막 날로 일정과 함께 바뀐다. 일정이 없으면 둘 다 비어 있다.
// - 일정 목록은 밖에서 직접 고칠 수 없다(replaceSchedules로만 바뀐다).
// - 예상 곡 수는 1 이상. 별칭은 공백·빈 값·중복을 정리한다. (숙소 노출 규칙은 공연장 - VenueLodgingRulesTest)
// - 비공개는 빈 칸이 있어도 저장된다. 공개 상태면 필수값(유형·공연명·포스터·기간·공연장, 내한이면 아티스트)이 있어야 한다.
// - 비공개 → 공개로 바뀌는 순간을 기록한다(이미 공개인 공연을 다시 공개로 저장해도 바뀌지 않는다).
class ConcertAdminRulesTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 4, 12, 0);

    private static Concert jpopConcert() {
        return Concert.builder().title("YUURI LIVE").category(ConcertCategory.STAGE).build();
    }

    private static Concert publishableJpopConcert() {
        Concert concert = Concert.builder()
                .title("YUURI LIVE")
                .category(ConcertCategory.STAGE)
                .posterUrl("https://poster")
                .linkedVenue(Venue.builder().name("인스파이어 아레나").address("인천광역시 중구").build())
                .artist(Artist.builder().name("Yuuri").nationality(Nationality.JP).build())
                .build();
        concert.replaceSchedules(List.of(slot(DEC_5, null), slot(DEC_6, null)));
        return concert;
    }

    private static void assertRejected(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- 유형 ----------

    @Test
    void 공연_유형은_비울_수_없다() {
        Concert concert = jpopConcert();

        assertRejected(() -> concert.changeCategory(null));
    }

    @Test
    void 페스티벌로_바꾸면_아티스트가_비워진다() {
        Concert concert = publishableJpopConcert();

        concert.changeCategory(ConcertCategory.FESTIVAL);

        assertThat(concert.getArtist()).isNull();
    }

    @Test
    void 페스티벌에는_아티스트를_둘_수_없다() {
        Concert festival = Concert.builder().title("SUMMER SONIC").category(ConcertCategory.FESTIVAL).build();

        assertRejected(() -> festival.changeArtist(Artist.builder().name("Yuuri").build()));
    }

    // ---------- 공연 일정 ----------

    private static final LocalDate DEC_5 = LocalDate.of(2026, 12, 5);
    private static final LocalDate DEC_6 = LocalDate.of(2026, 12, 6);
    private static final LocalDate DEC_12 = LocalDate.of(2026, 12, 12);

    private static ConcertSchedule.Slot slot(LocalDate date, LocalTime startTime) {
        return new ConcertSchedule.Slot(date, startTime);
    }

    @Test
    void 받은_순서와_상관없이_저장_전에도_일정이_날짜순이고_시작일_종료일이_첫날_마지막날이다() {
        Concert concert = jpopConcert();

        concert.replaceSchedules(List.of(slot(DEC_12, null), slot(DEC_5, LocalTime.of(18, 0)), slot(DEC_6, null)));

        assertThat(concert.getSchedules()).extracting(ConcertSchedule::getDate, ConcertSchedule::getStartTime)
                .containsExactly(
                        tuple(DEC_5, LocalTime.of(18, 0)),
                        tuple(DEC_6, null),
                        tuple(DEC_12, null));
        assertThat(concert.getStartDate()).isEqualTo(DEC_5);
        assertThat(concert.getEndDate()).isEqualTo(DEC_12);
    }

    @Test
    void 일정을_바꾸면_저장_전에도_새_날짜가_순서에_맞게_들어가고_시작일_종료일이_바로_바뀐다() {
        Concert concert = jpopConcert();
        concert.replaceSchedules(List.of(slot(DEC_5, null), slot(DEC_12, null)));

        concert.replaceSchedules(List.of(slot(DEC_12, null), slot(DEC_6, null)));

        assertThat(concert.getSchedules()).extracting(ConcertSchedule::getDate).containsExactly(DEC_6, DEC_12);
        assertThat(concert.getStartDate()).isEqualTo(DEC_6);
        assertThat(concert.getEndDate()).isEqualTo(DEC_12);
    }

    @Test
    void 일정을_비우면_날짜_미정이_된다() {
        Concert concert = jpopConcert();
        concert.replaceSchedules(List.of(slot(DEC_5, null)));

        concert.replaceSchedules(List.of());

        assertThat(concert.getSchedules()).isEmpty();
        assertThat(concert.getStartDate()).isNull();
        assertThat(concert.getEndDate()).isNull();
    }

    @Test
    void 같은_날짜가_두_번이거나_날짜가_비면_거절하고_일정은_그대로다() {
        Concert concert = jpopConcert();
        concert.replaceSchedules(List.of(slot(DEC_5, LocalTime.of(18, 0))));

        assertRejected(() -> concert.replaceSchedules(List.of(slot(DEC_6, null), slot(DEC_6, LocalTime.of(17, 0)))));
        assertRejected(() -> concert.replaceSchedules(List.of(slot(null, LocalTime.of(17, 0)))));
        assertRejected(() -> concert.replaceSchedules(Arrays.asList(slot(DEC_6, null), null)));
        assertRejected(() -> concert.replaceSchedules(null));

        assertThat(concert.getSchedules()).extracting(ConcertSchedule::getDate, ConcertSchedule::getStartTime)
                .containsExactly(tuple(DEC_5, LocalTime.of(18, 0)));
        assertThat(concert.getStartDate()).isEqualTo(DEC_5);
    }

    @Test
    void 일정_목록은_밖에서_직접_고칠_수_없다() {
        Concert concert = jpopConcert();
        concert.replaceSchedules(List.of(slot(DEC_5, null)));

        assertThatThrownBy(() -> concert.getSchedules().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(concert.getSchedules()).hasSize(1);
    }

    // ---------- 목록 정리 ----------

    @Test
    void 별칭은_공백_빈_값_중복을_정리하고_순서는_유지한다() {
        Concert concert = jpopConcert();

        concert.replaceTitleAliases(Arrays.asList(" 유우리 ", "", "유우리", null, "Yuuri"));

        assertThat(concert.getTitleAliases()).containsExactly("유우리", "Yuuri");
    }

    // ---------- 공개 상태 필수값 ----------

    @Test
    void 비공개는_필수값이_비어_있어도_저장된다() {
        Concert concert = jpopConcert(); // 포스터·기간·공연장·아티스트 없음

        concert.validateState();
    }

    @Test
    void 공개하려면_필수값이_모두_있어야_한다() {
        Concert noPoster = publishableJpopConcert();
        noPoster.updatePosterUrl(null);
        noPoster.changePublished(true, NOW);
        assertRejected(noPoster::validateState);

        Concert noVenue = publishableJpopConcert();
        noVenue.changeVenue(null);
        noVenue.changePublished(true, NOW);
        assertRejected(noVenue::validateState);

        Concert noPeriod = publishableJpopConcert();
        noPeriod.replaceSchedules(List.of());
        noPeriod.changePublished(true, NOW);
        assertRejected(noPeriod::validateState);

        Concert ready = publishableJpopConcert();
        ready.changePublished(true, NOW);
        ready.validateState(); // 모두 있으면 통과
    }

    @Test
    void 내한_공연은_아티스트가_있어야_공개된다() {
        Concert concert = publishableJpopConcert();
        concert.changeArtist(null);
        concert.changePublished(true, NOW);

        assertRejected(concert::validateState);
    }

    @Test
    void 페스티벌은_아티스트_없이_공개된다() {
        Concert festival = publishableJpopConcert();
        festival.changeCategory(ConcertCategory.FESTIVAL);
        festival.changePublished(true, NOW);

        festival.validateState();
    }

    // ---------- 공개 전환 시각 ----------

    @Test
    void 비공개에서_공개로_바뀌는_순간을_기록한다() {
        Concert concert = publishableJpopConcert();

        concert.changePublished(true, NOW);

        assertThat(concert.isPublished()).isTrue();
        assertThat(concert.getPublishedAt()).isEqualTo(NOW);
    }

    @Test
    void 이미_공개인_공연을_다시_공개로_저장해도_공개_시각은_바뀌지_않는다() {
        Concert concert = publishableJpopConcert();
        concert.changePublished(true, NOW);

        concert.changePublished(true, NOW.plusDays(1));

        assertThat(concert.getPublishedAt()).isEqualTo(NOW);
    }

    @Test
    void 비공개로_바꿨다가_다시_공개하면_새로_기록한다() {
        Concert concert = publishableJpopConcert();
        concert.changePublished(true, NOW);
        concert.changePublished(false, NOW.plusHours(1));

        concert.changePublished(true, NOW.plusDays(1));

        assertThat(concert.getPublishedAt()).isEqualTo(NOW.plusDays(1));
    }
}