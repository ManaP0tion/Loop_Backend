package com.loop.loop_backend.Concert.service;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Concert.domain.CompanionStatus;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertCreateRequest;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertDetailResponse;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertScheduleRequest;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertUpdateRequest;
import com.loop.loop_backend.Concert.dto.admin.TicketSaleRequest;
import com.loop.loop_backend.Concert.dto.admin.TicketSaleResponse;
import com.loop.loop_backend.Concert.domain.TicketVendorInfo;
import com.loop.loop_backend.Concert.repository.AdminConcertRepository;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Concert.repository.ticket.ConcertGeneralSaleRepository;
import com.loop.loop_backend.Concert.repository.ticket.ConcertPresaleRepository;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.Performance.service.PerformanceSync;
import com.loop.loop_backend.Setlist.repository.SetlistRepository;
import com.loop.loop_backend.Setlist.repository.SetlistVoteRepository;
import com.loop.loop_backend.Setlist.service.SetlistDataGuard;
import com.loop.loop_backend.Setlist.domain.Setlist;
import com.loop.loop_backend.Setlist.domain.SetlistType;
import com.loop.loop_backend.Song.domain.Song;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.Venue.domain.Venue;
import com.loop.loop_backend.Venue.repository.VenueRepository;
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
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

// 관리자 공연 등록·수정 요구사항(AD-01):
// - 직접 등록한 공연은 항상 비공개로 만들어진다.
// - 공연 일정은 날짜별로 받는다. 이어지지 않은 날짜도 되고, 요청 순서와 상관없이 날짜순으로 저장되며 DAY 번호도 날짜순이다.
//   시각은 비워 둘 수 있다. 같은 날짜가 두 번이면 400. []는 날짜 미정.
// - 시작일·종료일은 일정의 첫날·마지막 날이고 일정이 바뀌면 함께 바뀐다(따로 입력받지 않는다).
// - 수정에서 일정을 보내지 않으면 기존 일정이 그대로다. 보내면 그 목록이 새 일정이 되고, 날짜가 같은 일정은 ID가 유지된다.
// - 수정은 null이면 변경 없음. 목록은 보내면 통째로 교체되고 []는 비운다.
// - 공개 토글은 수정 요청에 들어 있다. 저장 결과가 공개 상태면 필수값을 검사하고, 실패하면 아무것도 반영되지 않는다.
// - 예매 정보(선예매·일반예매)도 수정 요청으로 함께 받는다. 보내면 통째로 교체, []는 비움, null은 유지. 예매처 이름은 필수.
// - 이미 공개된 기존 공연(공연장 미연결)은 수정하면서 공연장을 함께 골라야 한다.
// - 없는 공연·공연장·아티스트는 404.
// - 라인업·동행글이 가리키는 날짜는 지우거나 바꿀 수 없다(409, 동행글 먼저). 시각만 바꾸거나 DAY 번호만 밀리는 것은 된다.
//   409면 그 요청의 다른 변경(일정 추가·시각 변경·다른 필드)도 반영되지 않는다. 페스티벌이 아니게 되면 라인업 전체가 지워진다(AD-04).
@DataJpaTest
class AdminConcertServiceTest {

    @Autowired private ConcertRepository concertRepository;
    @Autowired private AdminConcertRepository adminConcertRepository;
    @Autowired private ArtistRepository artistRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private SetlistRepository setlistRepository;
    @Autowired private SetlistVoteRepository setlistVoteRepository;
    @Autowired private VenueRepository venueRepository;
    @Autowired private ConcertPresaleRepository presaleRepository;
    @Autowired private ConcertGeneralSaleRepository generalSaleRepository;
    @Autowired private CompanionPostRepository companionPostRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager em;

    private AdminConcertService service;
    private Venue venue;
    private Artist yuuri;

    @BeforeEach
    void setUp() {
        service = new AdminConcertService(concertRepository, adminConcertRepository, artistRepository, venueRepository,
                presaleRepository, generalSaleRepository, performanceRepository,
                new PerformanceSync(performanceRepository, new SetlistDataGuard(setlistRepository, setlistVoteRepository)),
                new ConcertScheduleGuard(companionPostRepository, performanceRepository));
        venue = venueRepository.save(Venue.builder().name("인스파이어 아레나").address("인천광역시 중구").build());
        yuuri = artistRepository.save(Artist.builder().name("Yuuri")
                .autoFetchConcerts(true).nationality(Nationality.JP).build());
    }

    private static AdminConcertUpdateRequest.AdminConcertUpdateRequestBuilder patch() {
        return AdminConcertUpdateRequest.builder();
    }

    private static AdminConcertScheduleRequest on(LocalDate date, LocalTime startTime) {
        return new AdminConcertScheduleRequest(date, startTime);
    }

    /** 시각 미정인 일정 요청 목록 */
    private static List<AdminConcertScheduleRequest> on(LocalDate... dates) {
        return Arrays.stream(dates).map(d -> on(d, null)).toList();
    }

    /** 테스트 준비용: 공연에 시각 미정인 일정을 넣는다 */
    private static void scheduleOn(Concert concert, LocalDate... dates) {
        concert.replaceSchedules(Arrays.stream(dates).map(d -> new ConcertSchedule.Slot(d, null)).toList());
    }

    private static Long scheduleIdOn(AdminConcertDetailResponse detail, LocalDate date) {
        return detail.schedules().stream().filter(s -> s.date().equals(date)).findFirst().orElseThrow().scheduleId();
    }

    private static void assertErrorCode(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }

    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    /** KOPIS 승인으로 만들어진 것처럼 포스터가 있는 비공개 내한 공연 */
    private Concert approvedConcert() {
        Concert concert = concertRepository.save(Concert.builder()
                .kopisId("PF297519")
                .title("YUURI LIVE [서울]")
                .category(ConcertCategory.STAGE)
                .posterUrl("https://poster")
                .build());
        scheduleOn(concert, LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 6));
        return concert;
    }

    // ---------- 직접 등록 ----------

    @Test
    void 직접_등록한_공연은_비공개로_만들어진다() {
        AdminConcertDetailResponse created = service.create(new AdminConcertCreateRequest(
                ConcertCategory.STAGE, "YUURI LIVE", List.of("유우리"),
                List.of(on(LocalDate.of(2026, 12, 5), LocalTime.of(18, 0)), on(LocalDate.of(2026, 12, 6), null)),
                venue.getId(), List.of(yuuri.getId()), 20, false, null, "https://yuuri-live.example.com", null, null,
                List.of(sale(null, "공식 안내")), List.of(sale(OCT_25, "NOL"))));

        assertThat(created.published()).isFalse();
        assertThat(created.publishedAt()).isNull();
        assertThat(created.presales()).singleElement()
                .satisfies(p -> assertThat(p.vendors()).extracting(TicketVendorInfo::name).containsExactly("공식 안내"));
        assertThat(created.generalSales()).singleElement()
                .satisfies(s -> assertThat(s.opensAt()).isEqualTo(OCT_25));
        assertThat(created.venue().id()).isEqualTo(venue.getId());
        assertThat(created.artists()).extracting(AdminConcertDetailResponse.ArtistSummary::name).containsExactly("Yuuri");
        assertThat(created.titleAliases()).containsExactly("유우리");
        assertThat(created.officialSiteUrl()).isEqualTo("https://yuuri-live.example.com");
    }

    // ---------- 특설 공식 사이트 ----------

    @Test
    void 공식_사이트는_수정으로_등록하고_null이면_유지된다() {
        Concert concert = approvedConcert();

        service.update(concert.getId(), patch().officialSiteUrl("  https://yuuri-live.example.com  ").build());
        AdminConcertDetailResponse kept = service.update(concert.getId(), patch().title("YUURI LIVE 2026").build());

        assertThat(kept.officialSiteUrl()).isEqualTo("https://yuuri-live.example.com");
    }

    @Test
    void 공식_사이트를_빈_문자열로_보내면_비워진다() {
        Concert concert = approvedConcert();
        service.update(concert.getId(), patch().officialSiteUrl("https://yuuri-live.example.com").build());

        AdminConcertDetailResponse cleared = service.update(concert.getId(), patch().officialSiteUrl("").build());

        assertThat(cleared.officialSiteUrl()).isNull();
    }

    @Test
    void 공식_사이트는_http_https_주소만_받는다() {
        Concert concert = approvedConcert();

        for (String invalid : List.of("javascript:alert(1)", "yuuri-live.example.com", "ftp://yuuri-live.example.com")) {
            assertThatThrownBy(() -> service.update(concert.getId(), patch().officialSiteUrl(invalid).build()))
                    .as(invalid)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(service.update(concert.getId(), patch().officialSiteUrl("http://yuuri-live.example.com").build())
                .officialSiteUrl()).isEqualTo("http://yuuri-live.example.com");
    }

    // ---------- 공연 공식 채널 ----------
    // 공연 공식 채널(인스타그램·X)은 페스티벌용이지만 유형과 상관없이 저장한다. 홈페이지는 공식 사이트(officialSiteUrl)를 쓴다.
    // 공식 사이트와 같은 규칙: http/https 주소만, 수정에서 null은 유지, ""는 비움.

    @Test
    @DisplayName("직접 등록할 때 보낸 공연 공식 채널이 저장된다")
    void create_WithOfficialChannels_SavesBoth() {
        // when
        AdminConcertDetailResponse created = service.create(new AdminConcertCreateRequest(
                ConcertCategory.FESTIVAL, "SUMMER SONIC 2026", null, null,
                null, null, null, false, null, "https://www.summersonic.com",
                "https://www.instagram.com/summersonic_official", "https://x.com/summer_sonic", null, null));
        flushAndClear();

        // then
        AdminConcertDetailResponse found = service.get(created.id());
        assertThat(found.officialSiteUrl()).isEqualTo("https://www.summersonic.com");
        assertThat(found.instagramUrl()).isEqualTo("https://www.instagram.com/summersonic_official");
        assertThat(found.xUrl()).isEqualTo("https://x.com/summer_sonic");
    }

    @Test
    @DisplayName("공연 공식 채널은 수정으로 등록하고, 보내지 않은(null) 채널은 유지된다")
    void update_OfficialChannels_NullKeepsValue() {
        // given
        Concert concert = approvedConcert();
        service.update(concert.getId(), patch()
                .instagramUrl("  https://www.instagram.com/yuuri_live  ").xUrl("https://x.com/yuuri_live").build());

        // when - 인스타그램만 바꾼다
        AdminConcertDetailResponse updated = service.update(concert.getId(),
                patch().instagramUrl("https://www.instagram.com/yuuri_live2").build());

        // then
        assertThat(updated.instagramUrl()).isEqualTo("https://www.instagram.com/yuuri_live2");
        assertThat(updated.xUrl()).isEqualTo("https://x.com/yuuri_live");
    }

    @Test
    @DisplayName("공연 공식 채널을 빈 문자열로 보내면 비워진다")
    void update_OfficialChannelsWithEmptyString_ClearsValue() {
        // given
        Concert concert = approvedConcert();
        service.update(concert.getId(), patch()
                .instagramUrl("https://www.instagram.com/yuuri_live").xUrl("https://x.com/yuuri_live").build());

        // when
        AdminConcertDetailResponse cleared = service.update(concert.getId(), patch().instagramUrl("").xUrl("").build());

        // then
        assertThat(cleared.instagramUrl()).isNull();
        assertThat(cleared.xUrl()).isNull();
    }

    @Test
    @DisplayName("공연 공식 채널은 http/https 주소만 받는다")
    void update_OfficialChannelsWithNonHttpUrl_ThrowsException() {
        // given
        Concert concert = approvedConcert();

        // when & then
        for (String invalid : List.of("javascript:alert(1)", "instagram.com/yuuri_live", "ftp://x.com/yuuri_live")) {
            assertThatThrownBy(() -> service.update(concert.getId(), patch().instagramUrl(invalid).build()))
                    .as("instagramUrl " + invalid).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.update(concert.getId(), patch().xUrl(invalid).build()))
                    .as("xUrl " + invalid).isInstanceOf(IllegalArgumentException.class);
        }
    }

    // ---------- 상세 ----------

    @Test
    void 상세의_공연_일정은_날짜순으로_일정_ID_DAY_날짜_시각이_나오고_미정_시각도_빠지지_않는다() {
        Concert concert = approvedConcert();
        concert.replaceSchedules(List.of(
                new ConcertSchedule.Slot(LocalDate.of(2026, 12, 12), LocalTime.of(17, 0)),
                new ConcertSchedule.Slot(LocalDate.of(2026, 12, 5), null)));
        flushAndClear();

        AdminConcertDetailResponse detail = service.get(concert.getId());

        assertThat(detail.schedules())
                .extracting(AdminConcertDetailResponse.Schedule::day, AdminConcertDetailResponse.Schedule::date,
                        AdminConcertDetailResponse.Schedule::startTime)
                .containsExactly(
                        tuple(1, LocalDate.of(2026, 12, 5), null),
                        tuple(2, LocalDate.of(2026, 12, 12), LocalTime.of(17, 0)));
        assertThat(detail.schedules()).extracting(AdminConcertDetailResponse.Schedule::scheduleId)
                .doesNotContainNull().doesNotHaveDuplicates();
        assertThat(detail.startDate()).isEqualTo(LocalDate.of(2026, 12, 5));
        assertThat(detail.endDate()).isEqualTo(LocalDate.of(2026, 12, 12));
    }

    @Test
    void 없는_공연은_조회하거나_수정할_수_없다() {
        assertErrorCode(() -> service.get(999L), ErrorCode.CONCERT_NOT_FOUND);
        assertErrorCode(() -> service.update(999L, patch().build()), ErrorCode.CONCERT_NOT_FOUND);
    }

    // ---------- 동행 기능 ON/OFF ----------
    // 관리자는 수정 요청의 토글(companionEnabled)로 공연별 동행을 켜고 끈다. null이면 유지.

    @Test
    @DisplayName("동행을 켜면 모집 중, 끄면 종료로 저장되고 상세에 나온다")
    void update_CompanionEnabled_TogglesStatus() {
        Concert concert = approvedConcert();
        flushAndClear();

        assertThat(service.update(concert.getId(), patch().companionEnabled(true).build()).companionStatus())
                .isEqualTo(CompanionStatus.OPEN);
        flushAndClear();
        assertThat(service.update(concert.getId(), patch().companionEnabled(false).build()).companionStatus())
                .isEqualTo(CompanionStatus.CLOSED);
    }

    @Test
    @DisplayName("동행 토글을 보내지 않으면(null) 동행 상태는 유지된다")
    void update_WithoutCompanionEnabled_KeepsStatus() {
        Concert concert = approvedConcert();
        flushAndClear();
        service.update(concert.getId(), patch().companionEnabled(true).build());
        flushAndClear();

        AdminConcertDetailResponse kept = service.update(concert.getId(), patch().title("YUURI LIVE 2026").build());

        assertThat(kept.companionStatus()).isEqualTo(CompanionStatus.OPEN);
    }

    // ---------- 부분 수정 ----------

    @Test
    void null인_필드는_바뀌지_않는다() {
        Concert concert = approvedConcert();
        concert.replaceTitleAliases(List.of("유우리"));
        flushAndClear();

        service.update(concert.getId(), patch().venueId(venue.getId()).build());
        flushAndClear();

        AdminConcertDetailResponse detail = service.get(concert.getId());
        assertThat(detail.title()).isEqualTo("YUURI LIVE [서울]");
        assertThat(detail.titleAliases()).containsExactly("유우리");
        assertThat(detail.startDate()).isEqualTo(LocalDate.of(2026, 12, 5));
        assertThat(detail.venue().id()).isEqualTo(venue.getId());
    }

    @Test
    void 목록은_보내면_통째로_교체되고_빈_목록이면_비워진다() {
        Concert concert = approvedConcert();
        concert.replaceTitleAliases(List.of("유우리", "Yuuri"));
        concert.changeArtist(yuuri);
        flushAndClear();

        service.update(concert.getId(), patch().titleAliases(List.of("유우리 내한")).artistIds(List.of()).build());
        flushAndClear();

        AdminConcertDetailResponse detail = service.get(concert.getId());
        assertThat(detail.titleAliases()).containsExactly("유우리 내한");
        assertThat(detail.artists()).isEmpty();
    }

    // ---------- 공연 일정 ----------

    private static final LocalDate DEC_5 = LocalDate.of(2026, 12, 5);
    private static final LocalDate DEC_6 = LocalDate.of(2026, 12, 6);
    private static final LocalDate DEC_8 = LocalDate.of(2026, 12, 8);
    private static final LocalDate DEC_12 = LocalDate.of(2026, 12, 12);

    private AdminConcertDetailResponse createWithSchedules(List<AdminConcertScheduleRequest> schedules) {
        return service.create(new AdminConcertCreateRequest(
                ConcertCategory.STAGE, "YUURI LIVE", null, schedules,
                null, null, null, false, null, null, null, null, null, null));
    }

    @Test
    void 이어지지_않은_날짜를_요청_순서와_상관없이_날짜순으로_등록하고_시각은_비워_둘_수_있다() {
        AdminConcertDetailResponse created = createWithSchedules(List.of(
                on(DEC_12, LocalTime.of(17, 0)), on(DEC_5, LocalTime.of(18, 0)), on(DEC_6, null)));

        assertThat(created.schedules())
                .extracting(AdminConcertDetailResponse.Schedule::day, AdminConcertDetailResponse.Schedule::date,
                        AdminConcertDetailResponse.Schedule::startTime)
                .containsExactly(
                        tuple(1, DEC_5, LocalTime.of(18, 0)),
                        tuple(2, DEC_6, null),
                        tuple(3, DEC_12, LocalTime.of(17, 0)));
        assertThat(created.schedules()).extracting(AdminConcertDetailResponse.Schedule::scheduleId).doesNotContainNull();
        assertThat(created.startDate()).isEqualTo(DEC_5);
        assertThat(created.endDate()).isEqualTo(DEC_12);
    }

    @Test
    void 같은_날짜가_두_번_오면_거절하고_기존_일정은_그대로다() {
        assertThatThrownBy(() -> createWithSchedules(List.of(on(DEC_5, LocalTime.of(18, 0)), on(DEC_5, null))))
                .isInstanceOf(IllegalArgumentException.class);

        Concert concert = approvedConcert();
        flushAndClear();
        assertThatThrownBy(() -> service.update(concert.getId(), patch().schedules(on(DEC_8, DEC_8)).build()))
                .isInstanceOf(IllegalArgumentException.class);
        em.clear();
        assertThat(service.get(concert.getId()).schedules()).extracting(AdminConcertDetailResponse.Schedule::date)
                .containsExactly(DEC_5, DEC_6);
    }

    @Test
    void 일정을_보내지_않거나_비우면_날짜_미정이다() {
        AdminConcertDetailResponse notSent = createWithSchedules(null);
        AdminConcertDetailResponse empty = createWithSchedules(List.of());

        for (AdminConcertDetailResponse created : List.of(notSent, empty)) {
            assertThat(created.schedules()).isEmpty();
            assertThat(created.startDate()).isNull();
            assertThat(created.endDate()).isNull();
        }
    }

    @Test
    void 수정에서_일정을_보내지_않으면_기존_일정이_그대로다() {
        Concert concert = approvedConcert(); // 12/5, 12/6
        flushAndClear();
        AdminConcertDetailResponse before = service.get(concert.getId());

        AdminConcertDetailResponse after = service.update(concert.getId(), patch().title("YUURI LIVE 2026").build());

        assertThat(after.schedules()).isEqualTo(before.schedules());
        assertThat(after.startDate()).isEqualTo(DEC_5);
        assertThat(after.endDate()).isEqualTo(DEC_6);
    }

    @Test
    void 수정에서_보낸_일정이_새_일정이_되고_날짜가_같은_일정은_ID가_유지된다() {
        Concert concert = approvedConcert(); // 12/5, 12/6
        flushAndClear();
        AdminConcertDetailResponse before = service.get(concert.getId());
        Long dec5 = scheduleIdOn(before, DEC_5);
        Long dec6 = scheduleIdOn(before, DEC_6);

        // 12/5는 시각만 바꾸고, 12/6은 빼고, 12/12를 더한다(= 12/6을 12/12로 옮기는 것)
        AdminConcertDetailResponse after = service.update(concert.getId(), patch()
                .schedules(List.of(on(DEC_12, null), on(DEC_5, LocalTime.of(19, 0)))).build());

        assertThat(after.schedules())
                .extracting(AdminConcertDetailResponse.Schedule::day, AdminConcertDetailResponse.Schedule::date,
                        AdminConcertDetailResponse.Schedule::startTime)
                .containsExactly(tuple(1, DEC_5, LocalTime.of(19, 0)), tuple(2, DEC_12, null));
        assertThat(scheduleIdOn(after, DEC_5)).isEqualTo(dec5);
        assertThat(scheduleIdOn(after, DEC_12)).isNotNull().isNotIn(dec5, dec6);
        assertThat(after.startDate()).isEqualTo(DEC_5);
        assertThat(after.endDate()).isEqualTo(DEC_12);

        flushAndClear();
        AdminConcertDetailResponse reloaded = service.get(concert.getId());
        assertThat(reloaded.schedules()).isEqualTo(after.schedules());
        assertThat(countScheduleRows(concert)).isEqualTo(2);
    }

    @Test
    void 가운데_날짜를_추가하면_DAY_번호만_밀리고_기존_일정_ID는_그대로다() {
        Concert concert = approvedConcert();
        concert.replaceSchedules(List.of(new ConcertSchedule.Slot(DEC_5, null), new ConcertSchedule.Slot(DEC_8, null),
                new ConcertSchedule.Slot(DEC_12, null)));
        flushAndClear();
        AdminConcertDetailResponse before = service.get(concert.getId());

        AdminConcertDetailResponse after = service.update(concert.getId(),
                patch().schedules(on(DEC_5, DEC_6, DEC_8, DEC_12)).build());

        assertThat(after.schedules()).extracting(AdminConcertDetailResponse.Schedule::day,
                        AdminConcertDetailResponse.Schedule::date)
                .containsExactly(tuple(1, DEC_5), tuple(2, DEC_6), tuple(3, DEC_8), tuple(4, DEC_12));
        for (LocalDate kept : List.of(DEC_5, DEC_8, DEC_12)) {
            assertThat(scheduleIdOn(after, kept)).isEqualTo(scheduleIdOn(before, kept));
        }
    }

    @Test
    void 공개된_공연의_일정을_모두_비우면_거절한다() {
        Concert concert = approvedConcert();
        concert.changeVenue(venue);
        concert.changeArtist(yuuri);
        concert.changePublished(true, LocalDateTime.now());
        flushAndClear();

        assertThatThrownBy(() -> service.update(concert.getId(), patch().schedules(List.of()).build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private long countScheduleRows(Concert concert) {
        return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = :id")
                .setParameter("id", concert.getId()).getSingleResult()).longValue();
    }

    @Test
    void 없는_공연장이나_아티스트로는_수정할_수_없다() {
        Concert concert = approvedConcert();

        assertErrorCode(() -> service.update(concert.getId(), patch().venueId(999L).build()), ErrorCode.VENUE_NOT_FOUND);
        assertErrorCode(() -> service.update(concert.getId(), patch().artistIds(List.of(999L)).build()),
                ErrorCode.ARTIST_NOT_FOUND);
    }

    // ---------- 예매 정보 (수정 화면의 저장 버튼으로 함께 저장) ----------

    private static final LocalDateTime OCT_20 = LocalDateTime.of(2026, 10, 20, 20, 0);
    private static final LocalDateTime OCT_25 = LocalDateTime.of(2026, 10, 25, 20, 0);

    private static TicketSaleRequest sale(LocalDateTime opensAt, String... vendorNames) {
        return new TicketSaleRequest(opensAt, Arrays.stream(vendorNames)
                .map(name -> new TicketSaleRequest.Vendor(name, "https://" + name)).toList());
    }

    @Test
    void 예매_정보를_보내면_선예매_일반예매가_각각_통째로_교체된다() {
        Concert concert = approvedConcert();
        flushAndClear();
        service.update(concert.getId(), patch()
                .presales(List.of(sale(OCT_20, "팬클럽")))
                .generalSales(List.of(sale(OCT_25, "NOL", "티켓링크")))
                .build());
        flushAndClear();

        service.update(concert.getId(), patch()
                .presales(List.of(sale(OCT_20, "팬클럽"), sale(null, "카드사")))
                .generalSales(List.of(sale(null, "멜론티켓")))
                .build());
        flushAndClear();

        AdminConcertDetailResponse detail = service.get(concert.getId());
        assertThat(detail.presales()).extracting(TicketSaleResponse::opensAt).containsExactly(OCT_20, null); // 일시 순, 미정은 뒤
        assertThat(detail.generalSales()).singleElement().satisfies(s -> {
            assertThat(s.opensAt()).isNull();
            assertThat(s.vendors()).extracting(TicketVendorInfo::name).containsExactly("멜론티켓");
        });
    }

    @Test
    void 예매_정보를_빈_목록으로_보내면_비워지고_null이면_그대로다() {
        Concert concert = approvedConcert();
        flushAndClear();
        service.update(concert.getId(), patch()
                .presales(List.of(sale(OCT_20, "팬클럽")))
                .generalSales(List.of(sale(OCT_25, "NOL")))
                .build());
        flushAndClear();

        service.update(concert.getId(), patch().presales(List.of()).title("제목만 수정").build());
        flushAndClear();

        AdminConcertDetailResponse detail = service.get(concert.getId());
        assertThat(detail.presales()).isEmpty();             // [] → 비움
        assertThat(detail.generalSales()).hasSize(1);        // null → 유지
    }

    @Test
    void 예매처_이름이_없으면_거절되고_예매_정보도_바뀌지_않는다() {
        Concert concert = approvedConcert();
        service.update(concert.getId(), patch().generalSales(List.of(sale(OCT_25, "NOL"))).build());
        flushAndClear();

        assertThatThrownBy(() -> service.update(concert.getId(), patch()
                .generalSales(List.of(new TicketSaleRequest(OCT_20, List.of(new TicketSaleRequest.Vendor(" ", "https://x")))))
                .build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- 공개 전환 ----------

    @Test
    void 필수값을_채우고_공개로_바꾸면_공개되고_공개_시각이_기록된다() {
        Concert concert = approvedConcert();
        flushAndClear();

        AdminConcertDetailResponse updated = service.update(concert.getId(), patch()
                .venueId(venue.getId()).artistIds(List.of(yuuri.getId())).published(true).build());

        assertThat(updated.published()).isTrue();
        assertThat(updated.publishedAt()).isNotNull();
    }

    @Test
    void 필수값이_빠진_채로_공개하려_하면_거절되고_아무것도_반영되지_않는다() {
        Concert concert = approvedConcert(); // 공연장·아티스트 없음
        flushAndClear();

        assertThatThrownBy(() -> service.update(concert.getId(), patch()
                .title("바뀐 제목").published(true).build()))
                .isInstanceOf(IllegalArgumentException.class);
        em.clear(); // 실패한 수정이 영속성 컨텍스트에 남아 있지 않게 비우고 DB 값을 본다

        Concert reloaded = concertRepository.findById(concert.getId()).orElseThrow();
        assertThat(reloaded.isPublished()).isFalse();
        assertThat(reloaded.getTitle()).isEqualTo("YUURI LIVE [서울]");
    }

    @Test
    void 공연장이_연결되지_않은_기존_공개_공연은_공연장을_함께_골라야_수정된다() {
        Concert legacy = concertRepository.save(ConcertFixtures.period(Concert.builder()
                .title("YUURI LIVE [서울]").category(ConcertCategory.STAGE).posterUrl("https://poster")
                .artist(yuuri).build(), LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 6)));
        legacy.changePublished(true, java.time.LocalDateTime.now()); // 기존 공연은 공개 상태
        flushAndClear();

        assertThatThrownBy(() -> service.update(legacy.getId(), patch().title("새 제목").build()))
                .isInstanceOf(IllegalArgumentException.class);
        em.clear();

        service.update(legacy.getId(), patch().title("새 제목").venueId(venue.getId()).build());
        flushAndClear();
        assertThat(service.get(legacy.getId()).title()).isEqualTo("새 제목");
    }

    // ---------- 라인업 정리 (AD-04) ----------
    // (라인업은 아직 DAY 번호로 출연일을 가진다. 일정 ID 참조로 바뀌는 것은 STEP 3)

    private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);
    private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);
    private static final LocalDate NOV_22 = LocalDate.of(2026, 11, 22);

    private Concert festivalWithLineupOnEveryDay() {
        Concert festival = concertRepository.save(Concert.builder()
                .title("SUMMER SONIC").category(ConcertCategory.FESTIVAL)
                .build());
        scheduleOn(festival, NOV_20, NOV_21, NOV_22);
        em.flush(); // 일정 id가 생겨야 라인업이 가리킬 수 있다
        // DAY마다 다른 아티스트 1팀(공연당 아티스트 1항목)
        for (int day = 1; day <= 3; day++) {
            Artist artist = artistRepository.save(Artist.builder().name("DAY" + day + " 아티스트").build());
            performanceRepository.save(Performance.builder().concert(festival).artist(artist)
                    .schedule(ConcertFixtures.day(festival, day)).displayOrder(day).build());
        }
        flushAndClear();
        return festival;
    }

    /** 라인업 항목별 출연 날짜(노출 순서대로) */
    private List<LocalDate> lineupDates(Concert concert) {
        return performanceRepository.findByConcertIdOrderByDisplayOrderAsc(concert.getId()).stream()
                .flatMap(p -> p.showDates().stream()).toList();
    }

    private List<Integer> lineupDays(Concert concert) {
        return performanceRepository.findByConcertIdOrderByDisplayOrderAsc(concert.getId()).stream()
                .flatMap(p -> p.dayNumbers().stream()).toList();
    }

    @Test
    void 라인업이_있는_날짜를_지우면_409이고_일정과_라인업이_그대로다() {
        Concert festival = festivalWithLineupOnEveryDay();

        assertErrorCode(() -> service.update(festival.getId(), patch().schedules(on(NOV_20, NOV_21)).build()),
                ErrorCode.CONCERT_SCHEDULE_HAS_LINEUP);
        em.clear();

        assertThat(service.get(festival.getId()).schedules()).extracting(AdminConcertDetailResponse.Schedule::date)
                .containsExactly(NOV_20, NOV_21, NOV_22);
        assertThat(lineupDates(festival)).containsExactly(NOV_20, NOV_21, NOV_22);
    }

    @Test
    void 일정을_건드리지_않는_수정은_라인업을_지우지_않는다() {
        Concert festival = festivalWithLineupOnEveryDay();

        service.update(festival.getId(), patch().title("SUMMER SONIC 2026").build());
        flushAndClear();

        assertThat(lineupDays(festival)).containsExactly(1, 2, 3);
    }

    @Test
    void 페스티벌을_내한_공연으로_바꾸면_라인업이_모두_지워진다() {
        Concert festival = festivalWithLineupOnEveryDay();

        service.update(festival.getId(), patch().category(ConcertCategory.STAGE).build());
        flushAndClear();

        assertThat(lineupDays(festival)).isEmpty();
    }

    @Test
    void 수정이_실패하면_라인업도_지워지지_않는다() {
        Concert festival = festivalWithLineupOnEveryDay();

        assertThatThrownBy(() -> service.update(festival.getId(), patch()
                .category(ConcertCategory.STAGE).published(true).build())) // 포스터·공연장이 없어 공개 불가
                .isInstanceOf(IllegalArgumentException.class);
        em.clear();

        assertThat(lineupDays(festival)).containsExactly(1, 2, 3);
    }

    // ---------- 출연 정보 동기화 ----------

    /** 출연 정보에 실제 셋리스트를 붙인다(셋리스트 데이터가 있는 상태). */
    private void attachSetlist(Performance performance) {
        Song song = Song.builder().artist(performance.getArtist()).titleOriginal("曲").sortOrder(1).build();
        em.persist(song);
        em.persist(Setlist.builder().performance(performance).type(SetlistType.ACTUAL).songs(List.of(song)).build());
        flushAndClear();
    }

    private Performance soloPerformanceOf(Concert concert) {
        return performanceRepository.findFirstByConcertId(concert.getId()).orElseThrow();
    }

    @Test
    @DisplayName("아티스트를 지정해 내한 공연을 만들면 출연 정보가 생기고 예상 곡 수가 저장된다")
    void create_WithArtistAndExpectedCount_CreatesSoloPerformance() {
        // when
        AdminConcertDetailResponse created = service.create(new AdminConcertCreateRequest(
                ConcertCategory.STAGE, "YUURI LIVE", null,
                on(LocalDate.of(2026, 12, 5)),
                null, List.of(yuuri.getId()), 18, false, null, null, null, null, null, null));
        flushAndClear();

        // then
        Performance solo = performanceRepository.findFirstByConcertId(created.id()).orElseThrow();
        assertThat(solo.getArtist().getId()).isEqualTo(yuuri.getId());
        assertThat(solo.getExpectedSongCount()).isEqualTo(18);
        assertThat(created.performanceId()).isEqualTo(solo.getId());
        assertThat(created.expectedSongCount()).isEqualTo(18);
    }

    @Test
    @DisplayName("예상 곡 수를 비워 두고 내한 공연을 만들면 25곡으로 저장되어 어드민 화면에도 보인다")
    void create_WithoutExpectedCount_Saves25() {
        // when
        AdminConcertDetailResponse created = service.create(new AdminConcertCreateRequest(
                ConcertCategory.STAGE, "YUURI LIVE", null,
                on(LocalDate.of(2026, 12, 5)),
                null, List.of(yuuri.getId()), null, false, null, null, null, null, null, null));
        flushAndClear();

        // then
        Performance solo = performanceRepository.findFirstByConcertId(created.id()).orElseThrow();
        assertThat(solo.getExpectedSongCount()).isEqualTo(25);
        assertThat(created.expectedSongCount()).isEqualTo(25);
    }

    @Test
    @DisplayName("내한 공연의 아티스트를 바꾸면 출연 정보는 유지되고 아티스트만 바뀐다")
    void update_WhenArtistChanged_KeepsPerformanceAndChangesArtist() {
        // given
        Concert concert = approvedConcert();
        service.update(concert.getId(), patch().artistIds(List.of(yuuri.getId())).build());
        flushAndClear();
        Long performanceId = soloPerformanceOf(concert).getId();
        Artist ado = artistRepository.save(Artist.builder().name("Ado").nationality(Nationality.JP).build());

        // when
        service.update(concert.getId(), patch().artistIds(List.of(ado.getId())).build());
        flushAndClear();

        // then
        Performance solo = soloPerformanceOf(concert);
        assertThat(solo.getId()).isEqualTo(performanceId);
        assertThat(solo.getArtist().getId()).isEqualTo(ado.getId());
    }

    @Test
    @DisplayName("내한 공연의 아티스트를 비우면 출연 정보가 지워지고, 셋리스트가 있으면 409로 막는다")
    void update_WhenArtistCleared_DeletesPerformanceUnlessSetlistExists() {
        // given
        Concert empty = approvedConcert();
        service.update(empty.getId(), patch().artistIds(List.of(yuuri.getId())).build());
        // approvedConcert는 KOPIS ID가 같아 (KOPIS ID, 아티스트) 유니크를 피하려고 다른 아티스트를 쓴다
        Artist ado = artistRepository.save(Artist.builder().name("Ado").nationality(Nationality.JP).build());
        Concert withSetlist = approvedConcert();
        service.update(withSetlist.getId(), patch().artistIds(List.of(ado.getId())).build());
        flushAndClear();
        attachSetlist(soloPerformanceOf(withSetlist));

        // when
        service.update(empty.getId(), patch().artistIds(List.of()).build());
        flushAndClear();

        // then
        assertThat(performanceRepository.findFirstByConcertId(empty.getId())).isEmpty();
        assertErrorCode(() -> service.update(withSetlist.getId(), patch().artistIds(List.of()).build()),
                ErrorCode.PERFORMANCE_HAS_SETLIST_DATA);
    }

    @Test
    @DisplayName("셋리스트가 있는 내한 공연을 페스티벌로 바꾸면 409이고 출연 정보는 지워지지 않는다")
    void update_WhenSoloWithSetlistChangedToFestival_ThrowsConflict() {
        // given
        Concert concert = approvedConcert();
        service.update(concert.getId(), patch().artistIds(List.of(yuuri.getId())).build());
        flushAndClear();
        Performance solo = soloPerformanceOf(concert);
        attachSetlist(solo);

        // when & then - 공연 유형 롤백은 요청 트랜잭션이 맡는다(@DataJpaTest는 테스트 전체가 한 트랜잭션이라 여기서 확인하지 않음)
        assertErrorCode(() -> service.update(concert.getId(), patch().category(ConcertCategory.FESTIVAL).build()),
                ErrorCode.PERFORMANCE_HAS_SETLIST_DATA);
        em.clear();
        assertThat(performanceRepository.findById(solo.getId())).isPresent();
    }

    @Test
    @DisplayName("셋리스트가 있는 헤드라이너가 출연하는 날짜를 지우려 하면 라인업 409이고 라인업·셋리스트는 그대로다")
    void update_WhenRemovingDateOfHeadlinerWithSetlist_ThrowsConflict() {
        // given
        Concert festival = festivalWithLineupOnEveryDay();
        Performance day3 = performanceRepository.findByConcertIdOrderByDisplayOrderAsc(festival.getId()).get(2);
        day3.changeHeadliner(true);
        em.flush();
        attachSetlist(day3);

        // when & then
        assertErrorCode(() -> service.update(festival.getId(), patch().schedules(on(NOV_20, NOV_21)).build()),
                ErrorCode.CONCERT_SCHEDULE_HAS_LINEUP);
        em.clear();
        assertThat(lineupDays(festival)).containsExactly(1, 2, 3);
        assertThat(setlistRepository.findByPerformanceId(day3.getId())).hasSize(1);
    }

    @Test
    @DisplayName("예상 곡 수는 페스티벌이나 아티스트 없는 내한 공연에는 정할 수 없다")
    void update_WithExpectedCountOnFestivalOrNoArtist_ThrowsInvalidInput() {
        // given
        Concert festival = festivalWithLineupOnEveryDay();
        Concert noArtist = approvedConcert();

        // when & then
        assertThatThrownBy(() -> service.update(festival.getId(), patch().expectedSongCount(12).build()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(noArtist.getId(), patch().expectedSongCount(12).build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- 숙소 (공연장 단위) ----------
    // 공연 화면에서 받은 숙소 노출 여부·딥링크는 연결된 공연장에 저장되어, 같은 공연장의 모든 공연에 적용된다.

    private static final String DEEPLINK = "https://trip.example/deeplink?trip_sub=PF297519";

    @Test
    @DisplayName("공연 수정으로 넣은 숙소는 연결된 공연장에 저장되어 같은 공연장의 다른 공연에도 나온다")
    void update_WithLodging_SavesToVenueAndAppliesToOtherConcerts() {
        // given
        Concert edited = approvedConcert();
        Concert sameVenue = approvedConcert();
        service.update(edited.getId(), patch().venueId(venue.getId()).build());
        service.update(sameVenue.getId(), patch().venueId(venue.getId()).build());

        // when
        service.update(edited.getId(), patch().lodgingVisible(true).lodgingUrl(DEEPLINK).build());
        flushAndClear();

        // then
        AdminConcertDetailResponse other = service.get(sameVenue.getId());
        assertThat(other.lodgingVisible()).isTrue();
        assertThat(other.lodgingUrl()).isEqualTo(DEEPLINK);
        Venue saved = venueRepository.findById(venue.getId()).orElseThrow();
        assertThat(saved.visibleLodgingUrl()).isEqualTo(DEEPLINK);
    }

    @Test
    @DisplayName("같은 요청에서 공연장을 바꾸면 숙소는 새 공연장에 저장되고 이전 공연장은 그대로다")
    void update_WithVenueChangeAndLodging_SavesToNewVenue() {
        // given
        Concert concert = approvedConcert();
        service.update(concert.getId(), patch().venueId(venue.getId()).build());
        Venue newVenue = venueRepository.save(Venue.builder().name("KSPO DOME").address("서울특별시 송파구").build());

        // when
        service.update(concert.getId(), patch().venueId(newVenue.getId()).lodgingVisible(true).lodgingUrl(DEEPLINK).build());
        flushAndClear();

        // then
        assertThat(venueRepository.findById(newVenue.getId()).orElseThrow().visibleLodgingUrl()).isEqualTo(DEEPLINK);
        assertThat(venueRepository.findById(venue.getId()).orElseThrow().getLodgingUrl()).isNull();
    }

    @Test
    @DisplayName("직접 등록할 때 보낸 숙소는 선택한 공연장에 저장된다")
    void create_WithVenueAndLodging_SavesToVenue() {
        // when
        AdminConcertDetailResponse created = service.create(new AdminConcertCreateRequest(
                ConcertCategory.STAGE, "YUURI LIVE", null, null,
                venue.getId(), null, null, true, DEEPLINK, null, null, null, null, null));
        flushAndClear();

        // then
        assertThat(created.lodgingVisible()).isTrue();
        assertThat(created.lodgingUrl()).isEqualTo(DEEPLINK);
        assertThat(venueRepository.findById(venue.getId()).orElseThrow().visibleLodgingUrl()).isEqualTo(DEEPLINK);
    }

    @Test
    @DisplayName("공연장이 없는 공연에서 숙소 노출을 켜거나 딥링크를 넣으면 400(IllegalArgumentException)이다")
    void update_WithoutVenue_WithLodging_ThrowsException() {
        // given
        Concert concert = approvedConcert();

        // when & then
        assertThatThrownBy(() -> service.update(concert.getId(), patch().lodgingVisible(true).build()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(concert.getId(), patch().lodgingUrl(DEEPLINK).build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("라인업이 출연하지 않는 날짜는 지울 수 있고, 출연 날짜는 그대로 DAY 번호만 당겨진다")
    void update_WhenRemovingDateWithoutLineup_KeepsLineupDates() {
        // given - DAY2·DAY3에 나오는 헤드라이너(셋리스트 있음), DAY1에는 아무도 없다
        Concert festival = concertRepository.save(Concert.builder()
                .title("SUMMER SONIC").category(ConcertCategory.FESTIVAL)
                .build());
        scheduleOn(festival, NOV_20, NOV_21, NOV_22);
        em.flush();
        Performance headliner = Performance.builder().concert(festival).artist(yuuri)
                .schedule(ConcertFixtures.day(festival, 2)).displayOrder(1).build();
        headliner.addSchedule(ConcertFixtures.day(festival, 3));
        headliner.changeHeadliner(true);
        performanceRepository.save(headliner);
        flushAndClear();
        attachSetlist(performanceRepository.findById(headliner.getId()).orElseThrow());

        // when - 11/20(DAY1)을 지운다
        service.update(festival.getId(), patch().schedules(on(NOV_21, NOV_22)).build());
        flushAndClear();

        // then - 출연 날짜는 그대로, DAY는 2·3 → 1·2
        Performance reloaded = performanceRepository.findById(headliner.getId()).orElseThrow();
        assertThat(reloaded.showDates()).containsExactly(NOV_21, NOV_22);
        assertThat(reloaded.dayNumbers()).containsExactly(1, 2);
        assertThat(setlistRepository.findByPerformanceId(headliner.getId())).hasSize(1);
    }

    // ---------- 일정 참조 보호 (동행글·라인업) ----------

    private int userSeq;

    private User savedUser() {
        String name = "u" + (++userSeq); // 닉네임은 8자까지
        User user = User.builder().authProvider(AuthProvider.KAKAO).providerId(name)
                .status(Status.ACTIVE).onboardingCompleted(true).build();
        user.completeOnboarding(name, LocalDate.of(2000, 1, 1), Gender.FEMALE);
        return userRepository.save(user);
    }

    /** DAY day를 관람일로 고른 동행글 */
    private void companionOn(Concert concert, int day) {
        Concert managed = concertRepository.findById(concert.getId()).orElseThrow();
        companionPostRepository.save(CompanionPost.builder().user(savedUser())
                .concert(managed).schedule(ConcertFixtures.day(managed, day))
                .activities(Set.of(CompanionActivity.MEAL)).build());
        flushAndClear();
    }

    @Test
    void 동행글이_있는_날짜를_지우면_409이다() {
        Concert concert = approvedConcert(); // 12/5, 12/6
        flushAndClear();
        companionOn(concert, 2);

        assertErrorCode(() -> service.update(concert.getId(), patch().schedules(on(DEC_5)).build()),
                ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
    }

    @Test
    void 동행글이_있는_날짜를_다른_날짜로_바꾸는_것도_409이다() {
        Concert concert = approvedConcert(); // 12/5, 12/6
        flushAndClear();
        companionOn(concert, 2);

        // 12/6 → 12/8: 12/6 일정을 지우고 12/8을 새로 만드는 것이라 막힌다
        assertErrorCode(() -> service.update(concert.getId(), patch().schedules(on(DEC_5, DEC_8)).build()),
                ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
    }

    @Test
    void 동행글과_라인업이_모두_있는_날짜면_동행글_409를_먼저_준다() {
        Concert festival = festivalWithLineupOnEveryDay();
        companionOn(festival, 3);

        assertErrorCode(() -> service.update(festival.getId(), patch().schedules(on(NOV_20, NOV_21)).build()),
                ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
    }

    @Test
    void 참조가_있는_날짜도_시각은_바꿀_수_있고_가운데_날짜를_넣어_DAY만_밀리는_것도_된다() {
        Concert festival = festivalWithLineupOnEveryDay(); // 11/20, 11/21, 11/22 모두 라인업
        companionOn(festival, 3);
        AdminConcertDetailResponse before = service.get(festival.getId());

        // 시각 변경 + 11/19 추가(앞에 끼워 넣어 DAY가 하나씩 밀린다)
        AdminConcertDetailResponse after = service.update(festival.getId(), patch().schedules(List.of(
                on(NOV_20, LocalTime.of(12, 0)), on(NOV_21, null), on(NOV_22, LocalTime.of(13, 0)),
                on(NOV_20.minusDays(1), null))).build());
        flushAndClear();

        assertThat(after.schedules()).extracting(AdminConcertDetailResponse.Schedule::day,
                        AdminConcertDetailResponse.Schedule::date)
                .containsExactly(tuple(1, NOV_20.minusDays(1)), tuple(2, NOV_20), tuple(3, NOV_21), tuple(4, NOV_22));
        for (LocalDate kept : List.of(NOV_20, NOV_21, NOV_22)) {
            assertThat(scheduleIdOn(after, kept)).isEqualTo(scheduleIdOn(before, kept));
        }
        assertThat(lineupDates(festival)).containsExactly(NOV_20, NOV_21, NOV_22);
        assertThat(lineupDays(festival)).containsExactly(2, 3, 4);
        assertThat(companionPostRepository.findAll()).singleElement()
                .satisfies(p -> assertThat(p.getWatchDate()).isEqualTo(NOV_22));
    }

    @Test
    void 참조가_없는_날짜는_지우거나_바꿀_수_있다() {
        Concert festival = festivalWithLineupOnEveryDay();
        // 11/23을 더했다가
        service.update(festival.getId(), patch().schedules(on(NOV_20, NOV_21, NOV_22, NOV_22.plusDays(1))).build());
        flushAndClear();

        // 11/23 → 11/25로 바꾸고, 다시 지운다
        service.update(festival.getId(), patch().schedules(on(NOV_20, NOV_21, NOV_22, NOV_22.plusDays(3))).build());
        flushAndClear();
        AdminConcertDetailResponse removed = service.update(festival.getId(), patch().schedules(on(NOV_20, NOV_21, NOV_22)).build());

        assertThat(removed.schedules()).extracting(AdminConcertDetailResponse.Schedule::date).containsExactly(NOV_20, NOV_21, NOV_22);
        assertThat(removed.endDate()).isEqualTo(NOV_22);
    }

    @Test
    @DisplayName("공연장이 없는 공연도 숙소 기본값(노출 끔, 빈 딥링크)을 보내면 저장된다")
    void update_WithoutVenue_WithDefaultLodgingValues_Succeeds() {
        // given
        Concert concert = approvedConcert();

        // when
        AdminConcertDetailResponse updated = service.update(concert.getId(),
                patch().title("YUURI LIVE 2026").lodgingVisible(false).lodgingUrl("").build());

        // then
        assertThat(updated.title()).isEqualTo("YUURI LIVE 2026");
        assertThat(updated.lodgingVisible()).isFalse();
        assertThat(updated.lodgingUrl()).isNull();
    }

    @Test
    @DisplayName("공연 수정에서 딥링크 없이 숙소 노출을 켜면 400(IllegalArgumentException)이고 공연장은 바뀌지 않는다")
    void update_VisibleWithoutUrl_ThrowsException() {
        // given
        Concert concert = approvedConcert();
        service.update(concert.getId(), patch().venueId(venue.getId()).build());

        // when & then
        assertThatThrownBy(() -> service.update(concert.getId(), patch().lodgingVisible(true).build()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(venue.isLodgingVisible()).isFalse();
    }
}
