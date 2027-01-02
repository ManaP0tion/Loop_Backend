package com.loop.loop_backend.Lineup.service;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Lineup.dto.LineupAddRequest;
import com.loop.loop_backend.Lineup.dto.LineupItemResponse;
import com.loop.loop_backend.Lineup.dto.LineupPatchRequests.Direction;
import com.loop.loop_backend.Lineup.dto.LineupResponse;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.Setlist.domain.Setlist;
import com.loop.loop_backend.Setlist.domain.SetlistType;
import com.loop.loop_backend.Setlist.repository.SetlistRepository;
import com.loop.loop_backend.Setlist.repository.SetlistVoteRepository;
import com.loop.loop_backend.Setlist.service.SetlistDataGuard;
import com.loop.loop_backend.Song.domain.Song;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.support.ConcertFixtures;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

// 라인업 관리(AD-04, BE-13) 요구사항:
// - DB 선택(여러 명) 또는 직접 입력(아티스트 DB에도 저장) 중 하나로 추가하고, 새 항목은 맨 뒤에 붙는다.
// - 출연일은 공연 일정 id로 받는다(테스트는 읽기 쉽게 DAY n → 그날 일정 id로 바꿔 쓴다). 이 공연의 일정이 아니면 400.
// - 공연당 아티스트 1항목. 같은 아티스트를 다른 날로 추가하면 그 항목의 출연일이 늘고(셋리스트·투표는 아티스트당 하나),
//   같은 날 중복은 409이고 아무것도 추가되지 않는다. 출연일 목록은 통째로 바꾼다. DAY5 이상도 된다.
// - 순서는 한 칸씩 이동(맨 앞 UP·맨 뒤 DOWN은 변화 없음).
// - 셋리 투표 대상 = 헤드라이너(자동 포함) + 관리자가 셋리 투표를 켠 아티스트, 공연당 최대 3명.
//   대상이 3명이면 새 헤드라이너 지정·셋리 투표 켜기는 400(이미 대상인 항목은 인원이 그대로라 통과). 헤드라이너는 셋리 투표를 끌 수 없다(400).
//   셋리 투표를 켜면 예상 곡 수가 비어 있을 때 20곡. 응답의 setlistVoteEnabled는 헤드라이너면 항상 true.
// - 다른 공연의 라인업 항목은 404. 응답은 항상 그 공연의 라인업 전체.
// - 셋리스트·투표가 있는 항목은 삭제·셋리 투표 대상에서 빼기(헤드라이너 해제·셋리 투표 끄기) 409. 예상 곡 수는 셋리 투표 대상만.
// - 동행 무대 검증: 고른 항목이 모두 그 공연 소속이고 그 관람일에 출연해야 하고, 미선택은 통과.
// - 유저용 조회(BE-14): DAY 목록(일정 id·DAY·날짜, 날짜순) + 셋리 투표 칩(셋리 투표 대상, 헤드라이너 먼저 → 노출 순서) + 노출 순서대로 전체.
//   비공개 공연 403, 라인업 없음·페스티벌 아님은 빈 목록.
@DataJpaTest
class LineupServiceTest {

    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private SetlistRepository setlistRepository;
    @Autowired private SetlistVoteRepository setlistVoteRepository;
    @Autowired private ConcertRepository concertRepository;
    @Autowired private ArtistRepository artistRepository;
    @Autowired private EntityManager em;

    private LineupService service;
    private Concert festival;   // 3일
    private Artist yoasobi;
    private Artist yuuri;
    private Artist vaundy;

    @BeforeEach
    void setUp() {
        service = new LineupService(performanceRepository, concertRepository, artistRepository,
                new SetlistDataGuard(setlistRepository, setlistVoteRepository));
        festival = saveFestival();
        yoasobi = artistRepository.save(Artist.builder().name("YOASOBI").build());
        yuuri = artistRepository.save(Artist.builder().name("Yuuri").build());
        vaundy = artistRepository.save(Artist.builder().name("Vaundy").build());
    }

    private Concert saveFestival() {
        return concertRepository.save(ConcertFixtures.scheduled(Concert.builder()
                .title("SUMMER SONIC").category(ConcertCategory.FESTIVAL).build(),
                LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 21), LocalDate.of(2026, 11, 22)));
    }

    /** festival의 DAY n 일정 id */
    private Long dayId(int day) {
        return dayId(festival, day);
    }

    private static Long dayId(Concert concert, int day) {
        return ConcertFixtures.day(concert, day).getId();
    }

    private List<Long> dayIds(int... days) {
        return Arrays.stream(days).mapToObj(this::dayId).toList();
    }

    private List<LineupItemResponse> select(int day, Artist... artists) {
        List<Long> ids = Arrays.stream(artists).map(Artist::getId).toList();
        return service.add(festival.getId(), new LineupAddRequest(dayId(day), ids, null, null, null));
    }

    private static void assertErrorCode(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }

    private Long idOf(List<LineupItemResponse> list, String name) {
        return list.stream().filter(r -> r.name().equals(name)).findFirst().orElseThrow().lineupId();
    }

    private void publish(Concert concert) {
        concertRepository.findById(concert.getId()).orElseThrow().changePublished(true, LocalDateTime.now());
    }

    /** 라인업 항목에 실제 셋리스트를 붙인다. */
    private void attachSetlist(Long lineupId) {
        Performance performance = em.find(Performance.class, lineupId);
        Song song = Song.builder().artist(performance.getArtist()).titleOriginal("曲").sortOrder(1).build();
        em.persist(song);
        em.persist(Setlist.builder().performance(performance).type(SetlistType.ACTUAL).songs(List.of(song)).build());
        em.flush();
    }

    // ---------- 추가 ----------

    @Test
    @DisplayName("DB에서 여러 명을 고르면 요청 순서대로 맨 뒤에 붙는다")
    void add_WithSelectedArtists_AppendsInRequestOrder() {
        // given
        select(1, yoasobi);

        // when
        List<LineupItemResponse> list = select(2, vaundy, yuuri);

        // then
        assertThat(list).extracting(LineupItemResponse::name, LineupItemResponse::days, LineupItemResponse::displayOrder)
                .containsExactly(tuple("YOASOBI", List.of(1), 1), tuple("Vaundy", List.of(2), 2), tuple("Yuuri", List.of(2), 3));
    }

    @Test
    @DisplayName("직접 입력하면 아티스트 DB에도 저장된다")
    void add_WithDirectInput_SavesArtistToo() {
        // when
        List<LineupItemResponse> list = service.add(festival.getId(),
                new LineupAddRequest(dayId(1), null, "  Ado ", "https://img/ado.png", Nationality.JP));

        // then
        assertThat(list).singleElement().satisfies(r -> {
            assertThat(r.name()).isEqualTo("Ado");
            assertThat(r.imageUrl()).isEqualTo("https://img/ado.png");
            assertThat(r.nationality()).isEqualTo(Nationality.JP);
        });
        assertThat(artistRepository.findAll()).extracting(Artist::getName).contains("Ado");
    }

    @Test
    @DisplayName("직접 입력에서 국적을 보내지 않으면 국적 없이(null) 저장된다")
    void add_WithDirectInputWithoutNationality_SavesNullNationality() {
        // when
        List<LineupItemResponse> list = service.add(festival.getId(),
                new LineupAddRequest(dayId(1), null, "새소년", null, null));

        // then
        assertThat(list).singleElement().satisfies(r -> assertThat(r.nationality()).isNull());
        assertThat(artistRepository.findByName("새소년")).get()
                .extracting(Artist::getNationality).isNull();
    }

    @Test
    @DisplayName("artistIds와 name을 둘 다 보내거나 둘 다 안 보내면 400")
    void add_WithBothOrNeitherInput_ThrowsInvalidInput() {
        // when & then
        assertThatThrownBy(() -> service.add(festival.getId(),
                new LineupAddRequest(dayId(1), List.of(yuuri.getId()), "Ado", null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.add(festival.getId(), new LineupAddRequest(dayId(1), List.of(), " ", null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("없는 아티스트를 고르면 404")
    void add_WithUnknownArtist_ThrowsArtistNotFound() {
        // when & then
        assertErrorCode(() -> service.add(festival.getId(), new LineupAddRequest(dayId(1), List.of(9999L), null, null, null)),
                ErrorCode.ARTIST_NOT_FOUND);
    }

    @Test
    @DisplayName("이미 있는 아티스트를 다른 날로 추가하면 새 항목 없이 출연일이 늘고 순서는 그대로다")
    void add_WhenArtistAlreadyInLineup_AddsDayToSameItem() {
        // given
        select(1, yuuri);
        select(1, vaundy);

        // when
        List<LineupItemResponse> list = select(3, yuuri);

        // then
        assertThat(list).extracting(LineupItemResponse::name, LineupItemResponse::days, LineupItemResponse::displayOrder)
                .containsExactly(tuple("Yuuri", List.of(1, 3), 1), tuple("Vaundy", List.of(1), 2));
        assertThat(performanceRepository.count()).isEqualTo(2);
    }

    @Test
    @DisplayName("같은 날에 이미 있는 아티스트가 섞이면 409이고 아무것도 추가되지 않는다")
    void add_WhenSameDayDuplicate_ThrowsConflictAndAddsNothing() {
        // given
        select(1, yuuri);

        // when & then
        assertErrorCode(() -> select(1, vaundy, yuuri), ErrorCode.DUPLICATE_LINEUP);
        em.clear();
        assertThat(service.list(festival.getId())).extracting(LineupItemResponse::name, LineupItemResponse::days)
                .containsExactly(tuple("Yuuri", List.of(1)));
    }

    @Test
    @DisplayName("이 공연의 일정이 아니면 400(INVALID_CONCERT_SCHEDULE)이고, 페스티벌이 아니면 400")
    void add_WithForeignScheduleOrNonFestival_ThrowsInvalidInput() {
        // given
        Concert solo = concertRepository.save(ConcertFixtures.scheduled(Concert.builder()
                .title("YUURI LIVE").category(ConcertCategory.STAGE).build(), LocalDate.of(2026, 11, 20)));
        Concert other = saveFestival();

        // when & then - 다른 공연의 일정, 없는 일정
        assertErrorCode(() -> service.add(festival.getId(),
                new LineupAddRequest(dayId(other, 1), List.of(yuuri.getId()), null, null, null)), ErrorCode.INVALID_CONCERT_SCHEDULE);
        assertErrorCode(() -> service.add(festival.getId(),
                new LineupAddRequest(9999L, List.of(yuuri.getId()), null, null, null)), ErrorCode.INVALID_CONCERT_SCHEDULE);
        // 단독 공연은 일정이 있어도 라인업을 만들 수 없다
        assertThatThrownBy(() -> service.add(solo.getId(),
                new LineupAddRequest(dayId(solo, 1), List.of(yuuri.getId()), null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(performanceRepository.count()).isZero();
    }

    @Test
    @DisplayName("DAY5 이상의 날에도 라인업을 추가할 수 있다")
    void add_OnDayFiveAndBeyond() {
        // given - 이어지지 않은 6일짜리 페스티벌
        festival = concertRepository.save(ConcertFixtures.scheduled(Concert.builder()
                .title("LONG FES").category(ConcertCategory.FESTIVAL).build(),
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 2), LocalDate.of(2026, 8, 8),
                LocalDate.of(2026, 8, 9), LocalDate.of(2026, 8, 15), LocalDate.of(2026, 8, 16)));

        // when
        select(5, yuuri);
        List<LineupItemResponse> list = select(6, yuuri);

        // then
        assertThat(list).singleElement().satisfies(r -> {
            assertThat(r.days()).containsExactly(5, 6);
            assertThat(r.scheduleIds()).containsExactly(dayId(5), dayId(6));
        });
    }

    @Test
    @DisplayName("없는 공연의 라인업을 조회하면 404")
    void list_WhenConcertNotFound_ThrowsConcertNotFound() {
        // when & then
        assertErrorCode(() -> service.list(9999L), ErrorCode.CONCERT_NOT_FOUND);
    }

    // ---------- 출연 DAY 변경 · 삭제 ----------

    @Test
    @DisplayName("출연일 목록을 통째로 바꾸고 빈 목록이나 이 공연의 일정이 아닌 id는 400")
    void replaceSchedules_ReplacesWholeListAndRejectsInvalid() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        Concert other = saveFestival();

        // when
        List<LineupItemResponse> list = service.replaceSchedules(festival.getId(), id, dayIds(3, 2));

        // then
        assertThat(list).singleElement().satisfies(r -> {
            assertThat(r.days()).containsExactly(2, 3);
            assertThat(r.scheduleIds()).containsExactly(dayId(2), dayId(3));
        });
        assertThatThrownBy(() -> service.replaceSchedules(festival.getId(), id, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertErrorCode(() -> service.replaceSchedules(festival.getId(), id, List.of(dayId(other, 1))),
                ErrorCode.INVALID_CONCERT_SCHEDULE);
    }

    @Test
    @DisplayName("출연일을 바꿔도 셋리스트는 그대로 남는다")
    void replaceSchedules_KeepsSetlist() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        service.changeHeadliner(festival.getId(), id, true);
        attachSetlist(id);

        // when
        service.replaceSchedules(festival.getId(), id, dayIds(2, 3));

        // then
        assertThat(setlistRepository.findByPerformanceId(id)).hasSize(1);
    }

    @Test
    @DisplayName("삭제하면 목록에서 빠지고 아티스트는 남는다")
    void delete_RemovesItemButKeepsArtist() {
        // given
        List<LineupItemResponse> list = select(1, yuuri, vaundy);

        // when
        List<LineupItemResponse> after = service.delete(festival.getId(), idOf(list, "Yuuri"));

        // then
        assertThat(after).extracting(LineupItemResponse::name).containsExactly("Vaundy");
        assertThat(artistRepository.findById(yuuri.getId())).isPresent();
    }

    @Test
    @DisplayName("다른 공연의 라인업 항목은 404")
    void delete_WhenItemOfOtherConcert_ThrowsLineupNotFound() {
        // given
        Long lineupId = select(1, yuuri).get(0).lineupId();
        Concert other = saveFestival();

        // when & then
        assertErrorCode(() -> service.delete(other.getId(), lineupId), ErrorCode.LINEUP_NOT_FOUND);
        assertErrorCode(() -> service.changeHeadliner(other.getId(), lineupId, true), ErrorCode.LINEUP_NOT_FOUND);
        assertErrorCode(() -> service.replaceSchedules(other.getId(), lineupId, List.of(dayId(other, 1))), ErrorCode.LINEUP_NOT_FOUND);
    }

    // ---------- 순서 · 헤드라이너 ----------

    @Test
    @DisplayName("한 칸씩 이동하고 맨 앞 UP과 맨 뒤 DOWN은 변화가 없다")
    void move_SwapsWithNeighborAndIgnoresEdges() {
        // given
        List<LineupItemResponse> list = select(1, yoasobi, yuuri, vaundy);

        // when & then
        assertThat(service.move(festival.getId(), idOf(list, "Vaundy"), Direction.UP))
                .extracting(LineupItemResponse::name).containsExactly("YOASOBI", "Vaundy", "Yuuri");
        assertThat(service.move(festival.getId(), idOf(list, "YOASOBI"), Direction.DOWN))
                .extracting(LineupItemResponse::name).containsExactly("Vaundy", "YOASOBI", "Yuuri");
        assertThat(service.move(festival.getId(), idOf(list, "Vaundy"), Direction.UP))
                .extracting(LineupItemResponse::name).containsExactly("Vaundy", "YOASOBI", "Yuuri");
        assertThat(service.move(festival.getId(), idOf(list, "Yuuri"), Direction.DOWN))
                .extracting(LineupItemResponse::name).containsExactly("Vaundy", "YOASOBI", "Yuuri");
    }

    @Test
    @DisplayName("받은 순서대로 노출 순서를 다시 매긴다")
    void reorder_WithAllIds_AppliesNewOrder() {
        // given
        List<LineupItemResponse> list = select(1, yoasobi, yuuri, vaundy);

        // when
        List<LineupItemResponse> after = service.reorder(festival.getId(),
                List.of(idOf(list, "Vaundy"), idOf(list, "YOASOBI"), idOf(list, "Yuuri")));

        // then
        assertThat(after).extracting(LineupItemResponse::name).containsExactly("Vaundy", "YOASOBI", "Yuuri");
        assertThat(after).extracting(LineupItemResponse::displayOrder).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("항목이 빠지거나 중복되거나 다른 공연 항목이 섞이면 400이고 순서는 그대로다")
    void reorder_WithMismatchedIds_ThrowsInvalidInput() {
        // given
        List<LineupItemResponse> list = select(1, yoasobi, yuuri);
        Long a = idOf(list, "YOASOBI"), b = idOf(list, "Yuuri");

        // when & then
        assertErrorCode(() -> service.reorder(festival.getId(), List.of(b)), ErrorCode.INVALID_INPUT);
        assertErrorCode(() -> service.reorder(festival.getId(), List.of(b, b)), ErrorCode.INVALID_INPUT);
        assertErrorCode(() -> service.reorder(festival.getId(), List.of(b, a, 999L)), ErrorCode.INVALID_INPUT);
        assertThat(service.list(festival.getId())).extracting(LineupItemResponse::name).containsExactly("YOASOBI", "Yuuri");
    }

    @Test
    @DisplayName("헤드라이너를 지정하고 해제할 수 있다")
    void changeHeadliner_SetsAndUnsets() {
        // given
        List<LineupItemResponse> list = select(1, yoasobi, yuuri);

        // when
        service.changeHeadliner(festival.getId(), idOf(list, "YOASOBI"), true);
        List<LineupItemResponse> after = service.changeHeadliner(festival.getId(), idOf(list, "Yuuri"), true);

        // then
        assertThat(after).extracting(LineupItemResponse::headliner).containsExactly(true, true);
        assertThat(service.changeHeadliner(festival.getId(), idOf(list, "Yuuri"), false))
                .extracting(LineupItemResponse::headliner).containsExactly(true, false);
    }

    @Test
    @DisplayName("셋리 투표 대상(헤드라이너)이 이미 3명이면 4번째 헤드라이너 지정은 400이고, 기존 헤드라이너 재지정은 통과한다")
    void changeHeadliner_WhenAlreadyThree_ThrowsInvalidInputForFourth() {
        // given
        Artist aimer = artistRepository.save(Artist.builder().name("Aimer").build());
        List<LineupItemResponse> list = select(1, yoasobi, yuuri, vaundy, aimer);
        service.changeHeadliner(festival.getId(), idOf(list, "YOASOBI"), true);
        service.changeHeadliner(festival.getId(), idOf(list, "Yuuri"), true);
        service.changeHeadliner(festival.getId(), idOf(list, "Vaundy"), true);

        // when & then
        assertThatThrownBy(() -> service.changeHeadliner(festival.getId(), idOf(list, "Aimer"), true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.changeHeadliner(festival.getId(), idOf(list, "Vaundy"), true))
                .filteredOn(LineupItemResponse::headliner).hasSize(3);
    }

    // ---------- 셋리 투표 ----------

    @Test
    @DisplayName("헤드라이너는 셋리 투표를 따로 켜지 않아도 셋리 투표 대상이다")
    void changeHeadliner_MakesSetlistVoteEnabled() {
        // given
        List<LineupItemResponse> list = select(1, yoasobi, yuuri);

        // when
        List<LineupItemResponse> after = service.changeHeadliner(festival.getId(), idOf(list, "YOASOBI"), true);

        // then
        assertThat(after).extracting(LineupItemResponse::name, LineupItemResponse::setlistVoteEnabled)
                .containsExactly(tuple("YOASOBI", true), tuple("Yuuri", false));
    }

    @Test
    @DisplayName("셋리 투표를 켜면 헤드라이너가 아니어도 대상이 되고 예상 곡 수가 20곡이 되며, 끄면 대상에서 빠진다")
    void changeSetlistVote_TogglesTargetAndFillsSongCount() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");

        // when
        List<LineupItemResponse> on = service.changeSetlistVote(festival.getId(), id, true);

        // then
        assertThat(on).singleElement().satisfies(r -> {
            assertThat(r.headliner()).isFalse();
            assertThat(r.setlistVoteEnabled()).isTrue();
            assertThat(r.expectedSongCount()).isEqualTo(20);
        });
        assertThat(service.changeSetlistVote(festival.getId(), id, false)).singleElement()
                .satisfies(r -> assertThat(r.setlistVoteEnabled()).isFalse());
    }

    @Test
    @DisplayName("헤드라이너 포함 셋리 투표 대상이 3명이면 4번째 셋리 투표 켜기와 새 헤드라이너 지정은 400이다")
    void setlistVoteTargets_WhenAlreadyThree_RejectsFourth() {
        // given - 헤드라이너 1명 + 셋리 투표 2명
        Artist aimer = artistRepository.save(Artist.builder().name("Aimer").build());
        List<LineupItemResponse> list = select(1, yoasobi, yuuri, vaundy, aimer);
        service.changeHeadliner(festival.getId(), idOf(list, "YOASOBI"), true);
        service.changeSetlistVote(festival.getId(), idOf(list, "Yuuri"), true);
        service.changeSetlistVote(festival.getId(), idOf(list, "Vaundy"), true);

        // when & then
        assertThatThrownBy(() -> service.changeSetlistVote(festival.getId(), idOf(list, "Aimer"), true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.changeHeadliner(festival.getId(), idOf(list, "Aimer"), true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.list(festival.getId())).filteredOn(LineupItemResponse::setlistVoteEnabled)
                .extracting(LineupItemResponse::name).containsExactly("YOASOBI", "Yuuri", "Vaundy");
    }

    @Test
    @DisplayName("대상이 3명이어도 이미 셋리 투표를 켠 아티스트를 헤드라이너로 바꾸는 건 인원이 그대로라 된다")
    void changeHeadliner_WhenAlreadySetlistVoteTarget_PassesAtLimit() {
        // given
        List<LineupItemResponse> list = select(1, yoasobi, yuuri, vaundy);
        service.changeHeadliner(festival.getId(), idOf(list, "YOASOBI"), true);
        service.changeSetlistVote(festival.getId(), idOf(list, "Yuuri"), true);
        service.changeSetlistVote(festival.getId(), idOf(list, "Vaundy"), true);

        // when
        List<LineupItemResponse> after = service.changeHeadliner(festival.getId(), idOf(list, "Yuuri"), true);

        // then
        assertThat(after).extracting(LineupItemResponse::name, LineupItemResponse::headliner, LineupItemResponse::setlistVoteEnabled)
                .containsExactly(tuple("YOASOBI", true, true), tuple("Yuuri", true, true), tuple("Vaundy", false, true));
    }

    @Test
    @DisplayName("헤드라이너의 셋리 투표를 끄려 하면 400이다")
    void changeSetlistVote_WhenDisablingHeadliner_ThrowsInvalidInput() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        service.changeHeadliner(festival.getId(), id, true);

        // when & then
        assertThatThrownBy(() -> service.changeSetlistVote(festival.getId(), id, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.list(festival.getId())).singleElement()
                .satisfies(r -> assertThat(r.setlistVoteEnabled()).isTrue());
    }

    @Test
    @DisplayName("셋리스트가 있는 아티스트는 셋리 투표를 끌 수 없다")
    void changeSetlistVote_WhenDisablingWithSetlistData_ThrowsConflict() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        service.changeSetlistVote(festival.getId(), id, true);
        attachSetlist(id);

        // when & then
        assertErrorCode(() -> service.changeSetlistVote(festival.getId(), id, false), ErrorCode.PERFORMANCE_HAS_SETLIST_DATA);
    }

    @Test
    @DisplayName("셋리 투표를 켜 둔 헤드라이너는 셋리스트가 있어도 해제할 수 있고 셋리 투표 대상으로 남는다")
    void changeHeadliner_WhenUnsettingWithSetlistVoteOn_StaysTarget() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        service.changeSetlistVote(festival.getId(), id, true);
        service.changeHeadliner(festival.getId(), id, true);
        attachSetlist(id);

        // when
        List<LineupItemResponse> after = service.changeHeadliner(festival.getId(), id, false);

        // then
        assertThat(after).singleElement().satisfies(r -> {
            assertThat(r.headliner()).isFalse();
            assertThat(r.setlistVoteEnabled()).isTrue();
        });
    }

    // ---------- 예상 셋리스트 곡 수 ----------

    @Test
    @DisplayName("헤드라이너 예상 곡 수를 정하면 라인업 응답에 담긴다")
    void changeExpectedSongCount_WhenHeadliner_UpdatesCount() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        service.changeHeadliner(festival.getId(), id, true);

        // when
        List<LineupItemResponse> list = service.changeExpectedSongCount(festival.getId(), id, 12);

        // then
        assertThat(list).singleElement().satisfies(r -> assertThat(r.expectedSongCount()).isEqualTo(12));
    }

    @Test
    @DisplayName("셋리 투표를 켠 아티스트는 헤드라이너가 아니어도 예상 곡 수를 정할 수 있다")
    void changeExpectedSongCount_WhenSetlistVoteEnabled_UpdatesCount() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        service.changeSetlistVote(festival.getId(), id, true);

        // when
        List<LineupItemResponse> list = service.changeExpectedSongCount(festival.getId(), id, 12);

        // then
        assertThat(list).singleElement().satisfies(r -> assertThat(r.expectedSongCount()).isEqualTo(12));
    }

    @Test
    @DisplayName("셋리 투표 대상이 아닌 항목에 예상 곡 수를 정하면 400")
    void changeExpectedSongCount_WhenNotHeadliner_ThrowsInvalidInput() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");

        // when & then
        assertThatThrownBy(() -> service.changeExpectedSongCount(festival.getId(), id, 12))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("셋리스트가 있는 헤드라이너는 해제할 수 없고, 지정은 그대로 된다")
    void changeHeadliner_WhenUnsettingWithSetlistData_ThrowsConflict() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        service.changeHeadliner(festival.getId(), id, true);
        attachSetlist(id);

        // when & then
        assertErrorCode(() -> service.changeHeadliner(festival.getId(), id, false), ErrorCode.PERFORMANCE_HAS_SETLIST_DATA);
        assertThat(service.changeHeadliner(festival.getId(), id, true)).singleElement()
                .satisfies(r -> assertThat(r.headliner()).isTrue());
    }

    @Test
    @DisplayName("셋리스트가 있는 라인업 항목은 삭제할 수 없다")
    void delete_WhenSetlistDataExists_ThrowsConflict() {
        // given
        Long id = idOf(select(1, yuuri), "Yuuri");
        service.changeHeadliner(festival.getId(), id, true);
        attachSetlist(id);

        // when & then
        assertErrorCode(() -> service.delete(festival.getId(), id), ErrorCode.PERFORMANCE_HAS_SETLIST_DATA);
        assertThat(service.list(festival.getId())).hasSize(1);
    }

    // ---------- 유저용 조회 (BE-14) ----------

    @Test
    @DisplayName("유저용 조회는 DAY 목록과 노출 순서대로 전체를 준다")
    void publicLineup_ReturnsDaysAndItemsInDisplayOrder() {
        // given
        List<LineupItemResponse> list = select(2, yoasobi, yuuri);
        select(1, vaundy);
        service.changeHeadliner(festival.getId(), idOf(list, "YOASOBI"), true);
        publish(festival);

        // when
        LineupResponse res = service.publicLineup(festival.getId());

        // then
        assertThat(res.days()).extracting(LineupResponse.Day::scheduleId, LineupResponse.Day::day, LineupResponse.Day::date)
                .containsExactly(
                        tuple(dayId(1), 1, LocalDate.of(2026, 11, 20)),
                        tuple(dayId(2), 2, LocalDate.of(2026, 11, 21)),
                        tuple(dayId(3), 3, LocalDate.of(2026, 11, 22)));
        assertThat(res.artists()).extracting(LineupItemResponse::name, LineupItemResponse::days, LineupItemResponse::headliner)
                .containsExactly(tuple("YOASOBI", List.of(2), true), tuple("Yuuri", List.of(2), false),
                        tuple("Vaundy", List.of(1), false));
    }

    @Test
    @DisplayName("셋리 투표 칩은 셋리 투표 대상만 헤드라이너 먼저, 그다음 노출 순서로 준다")
    void publicLineup_ReturnsSetlistVoteArtistsHeadlinerFirstThenDisplayOrder() {
        // given - 노출 순서 YOASOBI > Yuuri > Vaundy > Aimer, Vaundy가 헤드라이너, Aimer는 대상 아님
        Artist aimer = artistRepository.save(Artist.builder().name("Aimer").nameKo("에메").imageUrl("https://img/aimer.png").build());
        List<LineupItemResponse> list = select(1, yoasobi, yuuri, vaundy, aimer);
        service.changeSetlistVote(festival.getId(), idOf(list, "YOASOBI"), true);
        service.changeSetlistVote(festival.getId(), idOf(list, "Yuuri"), true);
        service.changeHeadliner(festival.getId(), idOf(list, "Vaundy"), true);
        publish(festival);

        // when
        LineupResponse res = service.publicLineup(festival.getId());

        // then
        assertThat(res.setlistVoteArtists())
                .extracting(LineupResponse.SetlistVoteArtist::lineupId, LineupResponse.SetlistVoteArtist::name,
                        LineupResponse.SetlistVoteArtist::headliner)
                .containsExactly(tuple(idOf(list, "Vaundy"), "Vaundy", true),
                        tuple(idOf(list, "YOASOBI"), "YOASOBI", false),
                        tuple(idOf(list, "Yuuri"), "Yuuri", false));
        assertThat(res.artists()).extracting(LineupItemResponse::name)
                .containsExactly("YOASOBI", "Yuuri", "Vaundy", "Aimer");
    }

    @Test
    @DisplayName("셋리 투표 칩 항목에는 칩을 그리고 순위 API를 부를 아티스트 정보가 담긴다")
    void publicLineup_SetlistVoteArtistCarriesChipFields() {
        // given
        Artist aimer = artistRepository.save(Artist.builder().name("Aimer").nameKo("에메").imageUrl("https://img/aimer.png").build());
        Long id = idOf(select(1, aimer), "Aimer");
        service.changeSetlistVote(festival.getId(), id, true);
        publish(festival);

        // when
        LineupResponse res = service.publicLineup(festival.getId());

        // then
        assertThat(res.setlistVoteArtists()).singleElement().satisfies(a -> {
            assertThat(a.lineupId()).isEqualTo(id);
            assertThat(a.artistId()).isEqualTo(aimer.getId());
            assertThat(a.name()).isEqualTo("Aimer");
            assertThat(a.nameKo()).isEqualTo("에메");
            assertThat(a.imageUrl()).isEqualTo("https://img/aimer.png");
            assertThat(a.headliner()).isFalse();
        });
    }

    @Test
    @DisplayName("여러 DAY에 나오는 헤드라이너는 항목 하나에 모든 출연 DAY와 헤드라이너 표시를 준다")
    void publicLineup_WhenHeadlinerOnSeveralDays_ReturnsOneItemWithAllDays() {
        // given - DAY1 = YOASOBI, DAY2·DAY3 = Yuuri 헤드라이너
        Long yoasobiId = idOf(select(1, yoasobi), "YOASOBI");
        Long yuuriId = idOf(select(2, yuuri), "Yuuri");
        select(3, yuuri);
        service.changeHeadliner(festival.getId(), yoasobiId, true);
        service.changeHeadliner(festival.getId(), yuuriId, true);
        publish(festival);

        // when
        LineupResponse res = service.publicLineup(festival.getId());

        // then
        assertThat(res.artists()).extracting(LineupItemResponse::name, LineupItemResponse::days, LineupItemResponse::headliner)
                .containsExactly(tuple("YOASOBI", List.of(1), true), tuple("Yuuri", List.of(2, 3), true));
    }

    @Test
    @DisplayName("라인업이 아직 없어도 DAY 목록과 빈 목록으로 응답한다")
    void publicLineup_WhenEmpty_ReturnsDaysAndEmptyList() {
        // given
        publish(festival);

        // when
        LineupResponse res = service.publicLineup(festival.getId());

        // then
        assertThat(res.days()).hasSize(3);
        assertThat(res.setlistVoteArtists()).isEmpty();
        assertThat(res.artists()).isEmpty();
    }

    @Test
    @DisplayName("비공개 공연의 라인업을 조회하면 403")
    void publicLineup_WhenConcertHidden_ThrowsConcertNotOpen() {
        // given
        select(1, yuuri);

        // when & then
        assertErrorCode(() -> service.publicLineup(festival.getId()), ErrorCode.CONCERT_NOT_OPEN);
    }

    @Test
    @DisplayName("페스티벌이 아니면 빈 라인업을 준다")
    void publicLineup_WhenNotFestival_ReturnsEmpty() {
        // given
        Concert solo = concertRepository.save(ConcertFixtures.scheduled(Concert.builder()
                .title("YUURI LIVE").category(ConcertCategory.STAGE).build(), LocalDate.of(2026, 11, 20)));
        publish(solo);

        // when
        LineupResponse res = service.publicLineup(solo.getId());

        // then
        assertThat(res.days()).isEmpty();
        assertThat(res.setlistVoteArtists()).isEmpty();
        assertThat(res.artists()).isEmpty();
    }

    // ---------- 동행 무대 검증 ----------

    @Test
    @DisplayName("그 공연·관람일에 출연하는 무대만 고르면 통과하고 미선택도 통과한다")
    void validateStages_WithStagesOnThatDay_Passes() {
        // given
        List<LineupItemResponse> list = select(1, yoasobi, yuuri);
        List<Long> ids = list.stream().map(LineupItemResponse::lineupId).toList();

        // when & then
        service.validateStages(festival.getId(), dayId(1), ids);
        service.validateStages(festival.getId(), dayId(1), List.of(ids.get(0), ids.get(0))); // 중복은 하나로 본다
        service.validateStages(festival.getId(), dayId(1), List.of());
        service.validateStages(festival.getId(), dayId(1), null);
    }

    @Test
    @DisplayName("여러 날에 나오는 무대는 출연한 날 어디서든 고를 수 있다")
    void validateStages_WhenStageOnSeveralDays_PassesForEachDay() {
        // given
        Long yuuriId = idOf(select(1, yuuri), "Yuuri");
        select(3, yuuri);

        // when & then
        service.validateStages(festival.getId(), dayId(1), List.of(yuuriId));
        service.validateStages(festival.getId(), dayId(3), List.of(yuuriId));
        assertThatThrownBy(() -> service.validateStages(festival.getId(), dayId(2), List.of(yuuriId)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("다른 날·다른 공연·없는 무대가 섞이면 400")
    void validateStages_WithForeignStage_ThrowsInvalidInput() {
        // given
        Long day1 = select(1, yoasobi).get(0).lineupId();
        Long day2 = idOf(select(2, yuuri), "Yuuri");
        Concert other = saveFestival();
        Long otherFestival = service.add(other.getId(), new LineupAddRequest(dayId(other, 1), List.of(vaundy.getId()), null, null, null))
                .get(0).lineupId();

        // when & then
        assertThatThrownBy(() -> service.validateStages(festival.getId(), dayId(1), List.of(day1, day2)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.validateStages(festival.getId(), dayId(1), List.of(day1, otherFestival)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.validateStages(festival.getId(), dayId(1), List.of(day1, 9999L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- 비연속 일정 · CSV 날짜 ----------

    @Test
    @DisplayName("이어지지 않은 일정이면 DAY 탭도 일정 날짜 그대로 날짜순이다")
    void publicLineup_WithNonConsecutiveSchedules_ListsScheduleDates() {
        // given - 12/5, 12/6, 12/12
        festival = concertRepository.save(ConcertFixtures.scheduled(Concert.builder()
                .title("WINTER FES").category(ConcertCategory.FESTIVAL).build(),
                LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 6)));
        select(3, yuuri);
        publish(festival);

        // when
        LineupResponse res = service.publicLineup(festival.getId());

        // then
        assertThat(res.days()).extracting(LineupResponse.Day::day, LineupResponse.Day::date).containsExactly(
                tuple(1, LocalDate.of(2026, 12, 5)), tuple(2, LocalDate.of(2026, 12, 6)), tuple(3, LocalDate.of(2026, 12, 12)));
        assertThat(res.artists()).singleElement().satisfies(r -> assertThat(r.days()).containsExactly(3));
    }

    @Test
    @DisplayName("CSV의 날짜는 그 공연에 등록된 일정으로만 찾고, 등록되지 않은 날짜는 400이다(다른 날에 붙이지 않는다)")
    void scheduleIdOn_FindsOnlyRegisteredDates() {
        // when & then
        assertThat(service.scheduleIdOn(festival.getId(), LocalDate.of(2026, 11, 21))).isEqualTo(dayId(2));
        assertErrorCode(() -> service.scheduleIdOn(festival.getId(), LocalDate.of(2026, 11, 23)),
                ErrorCode.INVALID_CONCERT_SCHEDULE);
    }
}
