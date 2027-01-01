package com.loop.loop_backend.CompanionHeart.service;

import com.loop.loop_backend.Block.repository.BlockRepository;
import com.loop.loop_backend.CompanionHeart.domain.CompanionHeart;
import com.loop.loop_backend.CompanionHeart.dto.HeartedConcertDetailDto;
import com.loop.loop_backend.CompanionHeart.dto.HeartedConcertListDto;
import com.loop.loop_backend.CompanionHeart.dto.HeartedConcertSummaryDto;
import com.loop.loop_backend.CompanionHeart.repository.CompanionHeartRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.dto.CompanionResponseDto;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.HashTag.domain.UserHashtag;
import com.loop.loop_backend.HashTag.repository.UserHashtagRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.Venue.domain.Venue;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.support.ConcertFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CompanionHeartServiceImplTest {

    @Mock CompanionHeartRepository companionHeartRepository;
    @Mock CompanionPostRepository companionPostRepository;
    @Mock ConcertRepository concertRepository;
    @Mock UserRepository userRepository;
    @Mock BlockRepository blockRepository;
    @Mock UserHashtagRepository userHashtagRepository;
    @InjectMocks CompanionHeartServiceImpl companionHeartService;

    private static final Long VIEWER_ID = 1L;
    private static final Long AUTHOR_ID = 2L;
    private static final Long COMPANION_ID = 10L;

    private User testUser(long id) {
        User user = User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId("kakao-" + id)
                .status(Status.ACTIVE)
                .onboardingCompleted(true)
                .build();
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    // 만료되지 않는 관람일(먼 미래). 만료를 보는 테스트는 날짜를 직접 준다
    private static final LocalDate FAR_FUTURE = LocalDate.now().plusYears(1);

    /** 이틀짜리 공연(DAY1, DAY2) */
    private Concert testConcert(long id, String title) {
        return testConcert(id, title, FAR_FUTURE);
    }

    /** startDate부터 이틀짜리 공연(DAY1 = startDate) */
    private Concert testConcert(long id, String title, LocalDate startDate) {
        Concert concert = Concert.builder().title(title).category(ConcertCategory.STAGE)
                .venue(title + " 공연장").build();
        ReflectionTestUtils.setField(concert, "id", id);
        return withSchedules(concert, startDate, 2);
    }

    /** mock 테스트라 저장하지 않으므로 일정에 id를 직접 붙인다 */
    private static Concert withSchedules(Concert concert, LocalDate start, int days) {
        return ConcertFixtures.withScheduleIds(ConcertFixtures.scheduledDays(concert, start, days));
    }

    private CompanionPost testPost(long id, User author, Concert concert, int day) {
        CompanionPost post = CompanionPost.builder()
                .user(author)
                .concert(concert)
                .schedule(ConcertFixtures.day(concert, day))
                .activities(Set.of(CompanionActivity.MEAL))
                .build();
        ReflectionTestUtils.setField(post, "id", id);
        return post;
    }

    // ── heartCompanion ───────────────────────────────────────────────────

    @Test
    void 하트를_누르면_저장된다() {
        User author = testUser(AUTHOR_ID);
        Concert concert = testConcert(100L, "콘서트1");
        CompanionPost post = testPost(COMPANION_ID, author, concert, 1);
        User viewer = testUser(VIEWER_ID);

        when(companionPostRepository.findById(COMPANION_ID)).thenReturn(Optional.of(post));
        when(companionHeartRepository.existsByUser_IdAndCompanionPost_Id(VIEWER_ID, COMPANION_ID)).thenReturn(false);
        when(userRepository.findById(VIEWER_ID)).thenReturn(Optional.of(viewer));

        companionHeartService.heartCompanion(VIEWER_ID, COMPANION_ID);

        verify(companionHeartRepository).save(any(CompanionHeart.class));
    }

    @Test
    void 본인_글에_하트를_누르면_SELF_HEART_NOT_ALLOWED_예외를_던진다() {
        User author = testUser(AUTHOR_ID);
        Concert concert = testConcert(100L, "콘서트1");
        CompanionPost post = testPost(COMPANION_ID, author, concert, 1);

        when(companionPostRepository.findById(COMPANION_ID)).thenReturn(Optional.of(post));

        assertThatThrownBy(() -> companionHeartService.heartCompanion(AUTHOR_ID, COMPANION_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.SELF_HEART_NOT_ALLOWED);

        verify(companionHeartRepository, never()).save(any());
    }

    @Test
    void 이미_하트한_상태에서_다시_누르면_에러_없이_저장도_하지_않는다() {
        User author = testUser(AUTHOR_ID);
        Concert concert = testConcert(100L, "콘서트1");
        CompanionPost post = testPost(COMPANION_ID, author, concert, 1);

        when(companionPostRepository.findById(COMPANION_ID)).thenReturn(Optional.of(post));
        when(companionHeartRepository.existsByUser_IdAndCompanionPost_Id(VIEWER_ID, COMPANION_ID)).thenReturn(true);

        companionHeartService.heartCompanion(VIEWER_ID, COMPANION_ID);

        verify(companionHeartRepository, never()).save(any());
    }

    @Test
    void 존재하지_않는_글에_하트를_누르면_COMPANION_POST_NOT_FOUND_예외를_던진다() {
        when(companionPostRepository.findById(COMPANION_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companionHeartService.heartCompanion(VIEWER_ID, COMPANION_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_NOT_FOUND);
    }

    // ── unheartCompanion ─────────────────────────────────────────────────

    @Test
    void 하트_취소시_기존_하트를_삭제한다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        Concert concert = testConcert(100L, "콘서트1");
        CompanionPost post = testPost(COMPANION_ID, author, concert, 1);
        CompanionHeart heart = CompanionHeart.builder().user(viewer).companionPost(post).build();

        when(companionHeartRepository.findByUser_IdAndCompanionPost_Id(VIEWER_ID, COMPANION_ID))
                .thenReturn(Optional.of(heart));

        companionHeartService.unheartCompanion(VIEWER_ID, COMPANION_ID);

        verify(companionHeartRepository).delete(heart);
    }

    @Test
    void 하트하지_않은_상태에서_취소해도_에러없이_아무일도_일어나지_않는다() {
        when(companionHeartRepository.findByUser_IdAndCompanionPost_Id(VIEWER_ID, COMPANION_ID))
                .thenReturn(Optional.empty());

        companionHeartService.unheartCompanion(VIEWER_ID, COMPANION_ID);

        verify(companionHeartRepository, never()).delete(any());
    }

    // ── getMyHeartedConcerts ─────────────────────────────────────────────

    @Test
    void 하트한_프로필들을_콘서트별로_묶고_최대_2개_미리보기와_전체_개수를_반환한다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        Concert concertA = testConcert(100L, "콘서트A");
        Concert concertB = testConcert(200L, "콘서트B");

        CompanionPost postA1 = testPost(11L, author, concertA, 1);
        CompanionPost postA2 = testPost(12L, author, concertA, 2);
        CompanionPost postA3 = testPost(13L, author, concertA, 1);
        CompanionPost postB1 = testPost(21L, author, concertB, 1);

        List<CompanionHeart> hearts = List.of(
                CompanionHeart.builder().user(viewer).companionPost(postA1).build(),
                CompanionHeart.builder().user(viewer).companionPost(postA2).build(),
                CompanionHeart.builder().user(viewer).companionPost(postA3).build(),
                CompanionHeart.builder().user(viewer).companionPost(postB1).build()
        );
        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID)).thenReturn(hearts);

        List<HeartedConcertSummaryDto> result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null).concerts();

        assertThat(result).hasSize(2);
        HeartedConcertSummaryDto concertAGroup = result.stream()
                .filter(g -> g.getConcertId().equals(100L)).findFirst().orElseThrow();
        assertThat(concertAGroup.getHeartCount()).isEqualTo(3);
        assertThat(concertAGroup.getCompanions()).hasSize(2);
        assertThat(concertAGroup.getVenue()).isEqualTo("콘서트A 공연장");

        HeartedConcertSummaryDto concertBGroup = result.stream()
                .filter(g -> g.getConcertId().equals(200L)).findFirst().orElseThrow();
        assertThat(concertBGroup.getHeartCount()).isEqualTo(1);
        assertThat(concertBGroup.getCompanions()).hasSize(1);
    }

    // 요구사항: 하트 탭의 공연 장소는 관리자 페이지(공연장 관리)에 보이는 공연장과 같아야 한다
    @Test
    void 관리자가_공연장을_연결한_공연은_하트탭에_그_공연장_이름이_나온다() {
        User viewer = testUser(VIEWER_ID);
        Concert concert = Concert.builder().title("콘서트").category(ConcertCategory.STAGE)
                .venue("올림픽공원 (KSPO DOME)").build(); // KOPIS 원본 장소명
        ReflectionTestUtils.setField(concert, "id", 100L);
        withSchedules(concert, FAR_FUTURE, 1);
        concert.changeVenue(Venue.builder().name("KSPO DOME").address("서울특별시 송파구").build());
        CompanionPost post = testPost(11L, testUser(AUTHOR_ID), concert, 1);
        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID))
                .thenReturn(List.of(CompanionHeart.builder().user(viewer).companionPost(post).build()));

        List<HeartedConcertSummaryDto> result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null).concerts();

        assertThat(result.get(0).getVenue()).isEqualTo("KSPO DOME");
    }

    @Test
    void 공연장이_아직_연결되지_않은_공연은_KOPIS_장소명이_나온다() {
        User viewer = testUser(VIEWER_ID);
        Concert concert = Concert.builder().title("콘서트").category(ConcertCategory.STAGE)
                .venue("올림픽공원 (KSPO DOME)").build();
        ReflectionTestUtils.setField(concert, "id", 100L);
        withSchedules(concert, FAR_FUTURE, 1);
        CompanionPost post = testPost(11L, testUser(AUTHOR_ID), concert, 1);
        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID))
                .thenReturn(List.of(CompanionHeart.builder().user(viewer).companionPost(post).build()));

        List<HeartedConcertSummaryDto> result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null).concerts();

        assertThat(result.get(0).getVenue()).isEqualTo("올림픽공원 (KSPO DOME)");
    }

    // ── 메인 미리보기(size)와 전체보기(totalCount) ──────────────────────────
    // 요구사항: 메인에는 공연을 size개만 보여주고, totalCount(하트한 공연 전체 수)로 전체보기 버튼을 판단한다.
    // 종료된 공연은 아래로 내려가므로, 메인 미리보기에는 진행 중인 공연이 먼저 담겨야 한다.

    // 공연마다 하트 1개씩, 인자 순서가 최근 하트순(맨 앞이 가장 최근)
    private void heartedInRecentOrder(Concert... concerts) {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        List<CompanionHeart> hearts = new java.util.ArrayList<>();
        for (int i = 0; i < concerts.length; i++) {
            CompanionPost post = testPost(1000L + i, author, concerts[i], 1);
            hearts.add(CompanionHeart.builder().user(viewer).companionPost(post).build());
        }
        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID)).thenReturn(hearts);
    }

    private Concert closedConcert(long id, String title) {
        Concert concert = testConcert(id, title);
        concert.changePublished(true, java.time.LocalDateTime.now());
        concert.changeCompanionEnabled(true);
        concert.changeCompanionEnabled(false); // 모집하다가 종료
        return concert;
    }

    private List<Long> concertIds(HeartedConcertListDto result) {
        return result.concerts().stream().map(HeartedConcertSummaryDto::getConcertId).toList();
    }

    @Test
    void size를_주면_공연을_그_개수만큼만_주고_totalCount는_하트한_공연_전체_수다() {
        heartedInRecentOrder(testConcert(1L, "A"), testConcert(2L, "B"), testConcert(3L, "C"),
                testConcert(4L, "D"), testConcert(5L, "E"));

        HeartedConcertListDto result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, 3);

        assertThat(concertIds(result)).containsExactly(1L, 2L, 3L);
        assertThat(result.totalCount()).isEqualTo(5);
    }

    @Test
    void size가_없으면_하트한_공연을_전부_준다() {
        heartedInRecentOrder(testConcert(1L, "A"), testConcert(2L, "B"), testConcert(3L, "C"),
                testConcert(4L, "D"));

        HeartedConcertListDto result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null);

        assertThat(concertIds(result)).containsExactly(1L, 2L, 3L, 4L);
        assertThat(result.totalCount()).isEqualTo(4);
    }

    @Test
    void 하트한_공연이_size보다_적으면_있는_만큼만_준다() {
        heartedInRecentOrder(testConcert(1L, "A"), testConcert(2L, "B"));

        HeartedConcertListDto result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, 3);

        assertThat(concertIds(result)).containsExactly(1L, 2L);
        assertThat(result.totalCount()).isEqualTo(2);
    }

    @Test
    void 종료된_공연은_최근에_하트했어도_아래로_내려가_메인_미리보기에서_밀려난다() {
        // 가장 최근에 하트한 두 공연이 종료된 공연
        heartedInRecentOrder(closedConcert(1L, "종료1"), closedConcert(2L, "종료2"),
                testConcert(3L, "A"), testConcert(4L, "B"), testConcert(5L, "C"));

        HeartedConcertListDto result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, 3);

        assertThat(concertIds(result)).containsExactly(3L, 4L, 5L);
        assertThat(result.totalCount()).isEqualTo(5); // 종료된 공연도 전체보기에 나오므로 센다
    }

    @Test
    void 진행_중인_공연이_size보다_적으면_남는_자리에_종료된_공연이_최근_하트순으로_들어간다() {
        heartedInRecentOrder(closedConcert(1L, "종료1"), testConcert(2L, "A"), closedConcert(3L, "종료2"),
                testConcert(4L, "B"));

        HeartedConcertListDto result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, 3);

        assertThat(concertIds(result)).containsExactly(2L, 4L, 1L);
    }

    @Test
    void 전체보기도_진행_중인_공연이_위_종료된_공연이_아래이고_각각_최근_하트순이다() {
        heartedInRecentOrder(closedConcert(1L, "종료1"), testConcert(2L, "A"), closedConcert(3L, "종료2"),
                testConcert(4L, "B"));

        HeartedConcertListDto result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null);

        assertThat(concertIds(result)).containsExactly(2L, 4L, 1L, 3L);
    }

    @Test
    void 하트탭에서_제외된_프로필만_있는_공연은_totalCount에_세지_않는다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        CompanionPost visible = testPost(11L, author, testConcert(1L, "A"), 1);
        CompanionPost hidden = testPost(12L, author, testConcert(2L, "B"), 1);
        hidden.toggleVisible(false);
        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID)).thenReturn(List.of(
                CompanionHeart.builder().user(viewer).companionPost(visible).build(),
                CompanionHeart.builder().user(viewer).companionPost(hidden).build()));

        HeartedConcertListDto result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, 3);

        assertThat(concertIds(result)).containsExactly(1L);
        assertThat(result.totalCount()).isEqualTo(1);
    }

    @Test
    void size가_1보다_작으면_잘못된_입력이다() {
        assertThatThrownBy(() -> companionHeartService.getMyHeartedConcerts(VIEWER_ID, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 작성자가_비공개로_전환한_프로필은_하트탭에서_제외된다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        Concert concert = testConcert(100L, "콘서트A");

        CompanionPost visiblePost = testPost(11L, author, concert, 1);
        CompanionPost hiddenPost = testPost(12L, author, concert, 1);
        hiddenPost.toggleVisible(false);

        List<CompanionHeart> hearts = List.of(
                CompanionHeart.builder().user(viewer).companionPost(visiblePost).build(),
                CompanionHeart.builder().user(viewer).companionPost(hiddenPost).build()
        );
        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID)).thenReturn(hearts);

        List<HeartedConcertSummaryDto> result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null).concerts();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getHeartCount()).isEqualTo(1);
    }

    @Test
    void 작성자가_탈퇴한_프로필은_하트탭에서_제외된다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        ReflectionTestUtils.setField(author, "status", Status.WITHDRAWN);
        Concert concert = testConcert(100L, "콘서트A");
        CompanionPost post = testPost(11L, author, concert, 1);

        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID))
                .thenReturn(List.of(CompanionHeart.builder().user(viewer).companionPost(post).build()));

        List<HeartedConcertSummaryDto> result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null).concerts();

        assertThat(result).isEmpty();
    }

    @Test
    void 차단_관계가_있는_작성자의_프로필은_하트탭에서_제외된다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        Concert concert = testConcert(100L, "콘서트A");
        CompanionPost post = testPost(11L, author, concert, 1);

        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID))
                .thenReturn(List.of(CompanionHeart.builder().user(viewer).companionPost(post).build()));
        when(blockRepository.findBlockedRelatedUserIds(VIEWER_ID, List.of(AUTHOR_ID)))
                .thenReturn(List.of(AUTHOR_ID));

        List<HeartedConcertSummaryDto> result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null).concerts();

        assertThat(result).isEmpty();
    }

    @Test
    void 관람일이_지난_프로필은_하트탭에서_제외된다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        Concert pastConcert = testConcert(100L, "콘서트A", LocalDate.now().minusDays(2));
        Concert upcomingConcert = testConcert(200L, "콘서트B", LocalDate.now().plusDays(1));

        CompanionPost expiredPost = testPost(11L, author, pastConcert, 1);
        CompanionPost activePost = testPost(21L, author, upcomingConcert, 1);

        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID))
                .thenReturn(List.of(
                        CompanionHeart.builder().user(viewer).companionPost(expiredPost).build(),
                        CompanionHeart.builder().user(viewer).companionPost(activePost).build()
                ));

        List<HeartedConcertSummaryDto> result = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null).concerts();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getConcertId()).isEqualTo(200L);
    }

    // ── getMyHeartedCompanionsByConcert ──────────────────────────────────

    @Test
    void 콘서트_상세_조회시_관람일별로_묶어서_반환한다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        Concert concert = testConcert(100L, "콘서트A");

        CompanionPost postDay1 = testPost(11L, author, concert, 1);
        CompanionPost postDay2 = testPost(12L, author, concert, 2);

        when(concertRepository.findById(100L)).thenReturn(Optional.of(concert));
        when(companionHeartRepository.findAllByUser_IdAndCompanionPost_Concert_IdOrderByCreatedAtDesc(VIEWER_ID, 100L))
                .thenReturn(List.of(
                        CompanionHeart.builder().user(viewer).companionPost(postDay1).build(),
                        CompanionHeart.builder().user(viewer).companionPost(postDay2).build()
                ));

        HeartedConcertDetailDto result = companionHeartService.getMyHeartedCompanionsByConcert(VIEWER_ID, 100L);

        assertThat(result.getConcertId()).isEqualTo(100L);
        assertThat(result.getDays()).containsOnlyKeys("DAY1", "DAY2");
        assertThat(result.getDays().get("DAY1")).hasSize(1);
        assertThat(result.getDays().get("DAY1").get(0).getScheduleId()).isEqualTo(ConcertFixtures.scheduleId(100L, 1));
        assertThat(result.getDays().get("DAY2").get(0).getWatchDate()).isEqualTo(FAR_FUTURE.plusDays(1));
    }

    @Test
    void 관람일별_묶음은_DAY_번호순이고_DAY10도_DAY2_뒤에_온다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        Concert concert = Concert.builder().title("10일 페스티벌").category(ConcertCategory.FESTIVAL).build();
        ReflectionTestUtils.setField(concert, "id", 100L);
        withSchedules(concert, FAR_FUTURE, 10);
        CompanionPost day10 = testPost(11L, author, concert, 10);
        CompanionPost day2 = testPost(12L, author, concert, 2);
        when(concertRepository.findById(100L)).thenReturn(Optional.of(concert));
        when(companionHeartRepository.findAllByUser_IdAndCompanionPost_Concert_IdOrderByCreatedAtDesc(VIEWER_ID, 100L))
                .thenReturn(List.of(CompanionHeart.builder().user(viewer).companionPost(day10).build(),
                        CompanionHeart.builder().user(viewer).companionPost(day2).build()));

        HeartedConcertDetailDto result = companionHeartService.getMyHeartedCompanionsByConcert(VIEWER_ID, 100L);

        assertThat(result.getDays().keySet()).containsExactly("DAY2", "DAY10");
    }

    // 관심 프로필 전체보기 v2: day 구분 안에서 최근 하트한 순으로 보여준다(조회가 최근 하트순, 묶을 때 그 순서를 유지)
    @Test
    void 콘서트_상세_조회시_관람일_안에서_최근_하트한_순서를_유지한다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        Concert concert = testConcert(100L, "콘서트A");
        CompanionPost recent = testPost(11L, author, concert, 1);
        CompanionPost older = testPost(12L, author, concert, 1);

        when(concertRepository.findById(100L)).thenReturn(Optional.of(concert));
        when(companionHeartRepository.findAllByUser_IdAndCompanionPost_Concert_IdOrderByCreatedAtDesc(VIEWER_ID, 100L))
                .thenReturn(List.of(
                        CompanionHeart.builder().user(viewer).companionPost(recent).build(),
                        CompanionHeart.builder().user(viewer).companionPost(older).build()
                ));

        HeartedConcertDetailDto result = companionHeartService.getMyHeartedCompanionsByConcert(VIEWER_ID, 100L);

        assertThat(result.getDays().get("DAY1")).extracting(CompanionResponseDto::getCompanionId)
                .containsExactly(11L, 12L);
    }

    // 관심 프로필 카드에도 작성자 성격(해시태그)을 보여준다. 성격이 없는 작성자는 빈 목록.
    private UserHashtag hashtag(long id, User owner, String tag) {
        UserHashtag h = UserHashtag.builder().user(owner).tag(tag).build();
        ReflectionTestUtils.setField(h, "id", id);
        return h;
    }

    @Test
    void 하트탭_메인과_전체보기의_프로필에_작성자_성격이_붙는다() {
        User viewer = testUser(VIEWER_ID);
        User author = testUser(AUTHOR_ID);
        User noTagAuthor = testUser(3L);
        Concert concert = testConcert(100L, "콘서트A");
        CompanionPost tagged = testPost(11L, author, concert, 1);
        CompanionPost untagged = testPost(12L, noTagAuthor, concert, 1);
        List<CompanionHeart> hearts = List.of(
                CompanionHeart.builder().user(viewer).companionPost(tagged).build(),
                CompanionHeart.builder().user(viewer).companionPost(untagged).build());

        when(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(VIEWER_ID)).thenReturn(hearts);
        when(companionHeartRepository.findAllByUser_IdAndCompanionPost_Concert_IdOrderByCreatedAtDesc(VIEWER_ID, 100L))
                .thenReturn(hearts);
        when(concertRepository.findById(100L)).thenReturn(Optional.of(concert));
        when(userHashtagRepository.findAllByUser_IdInOrderByIdAsc(any()))
                .thenReturn(List.of(hashtag(1L, author, "낯가림"), hashtag(2L, author, "계획형")));

        List<CompanionResponseDto> preview = companionHeartService.getMyHeartedConcerts(VIEWER_ID, null).concerts().get(0).getCompanions();
        List<CompanionResponseDto> day1 = companionHeartService.getMyHeartedCompanionsByConcert(VIEWER_ID, 100L)
                .getDays().get("DAY1");

        for (List<CompanionResponseDto> profiles : List.of(preview, day1)) {
            assertThat(profiles.get(0).getHashtags()).extracting(CompanionResponseDto.HashtagSummary::getTag)
                    .containsExactly("낯가림", "계획형");
            assertThat(profiles.get(1).getHashtags()).isEmpty();
        }
    }

    @Test
    void 존재하지_않는_콘서트_상세_조회시_CONCERT_NOT_FOUND_예외를_던진다() {
        when(concertRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companionHeartService.getMyHeartedCompanionsByConcert(VIEWER_ID, 999L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.CONCERT_NOT_FOUND);
    }
}