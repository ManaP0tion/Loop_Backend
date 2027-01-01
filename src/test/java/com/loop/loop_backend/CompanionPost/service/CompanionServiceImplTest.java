package com.loop.loop_backend.CompanionPost.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loop.loop_backend.Block.repository.BlockRepository;
import com.loop.loop_backend.CompanionHeart.repository.CompanionHeartRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.domain.WatchStyle;
import com.loop.loop_backend.CompanionPost.dto.CompanionDetailResponseDto;
import com.loop.loop_backend.CompanionPost.dto.CompanionRequestDto;
import com.loop.loop_backend.CompanionPost.dto.CompanionResponseDto;
import com.loop.loop_backend.CompanionPost.dto.CompanionUpdateRequestDto;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.FavoriteArtist.domain.FavoriteArtist;
import com.loop.loop_backend.FavoriteArtist.repository.FavoriteArtistRepository;
import com.loop.loop_backend.FavoriteArtist.repository.UserArtistId;
import com.loop.loop_backend.HashTag.domain.UserHashtag;
import com.loop.loop_backend.HashTag.repository.UserHashtagRepository;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.common.dto.PageResponseDto;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.support.ConcertFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import com.loop.loop_backend.CompanionPost.event.CompanionCreatedEvent;
import com.loop.loop_backend.Concert.domain.CompanionStatus;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CompanionServiceImplTest {

    @Mock UserRepository userRepository;
    @Mock ConcertRepository concertRepository;
    @Mock CompanionPostRepository companionPostRepository;
    @Mock UserHashtagRepository userHashtagRepository;
    @Mock FavoriteArtistRepository favoriteArtistRepository;
    @Mock BlockRepository blockRepository;
    @Mock CompanionHeartRepository companionHeartRepository;
    @Mock ApplicationEventPublisher eventPublisher;
    @InjectMocks CompanionServiceImpl companionService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private User user;
    private Concert concert;

    @BeforeEach
    void setUp() {
        user = User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId("kakao-1")
                .status(Status.ACTIVE)
                .onboardingCompleted(true)
                .build();

        concert = stubConcert(10L);

        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(userRepository.findById(999L)).thenReturn(Optional.empty());

        when(concertRepository.findById(10L)).thenReturn(Optional.of(concert));
        when(concertRepository.findById(999L)).thenReturn(Optional.empty());

        when(companionPostRepository.saveAndFlush(any(CompanionPost.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    // 만료되지 않는 관람일(먼 미래). 관람일 만료를 보는 테스트는 날짜를 직접 준다
    private static final LocalDate FAR_FUTURE = LocalDate.now().plusYears(1);
    // stubConcert(10L)의 DAY1 일정 id
    private static final long DAY1_OF_10 = ConcertFixtures.scheduleId(10L, 1);

    // 동행 모집 중인 공개 공연 (등록 가능). 일정 하나(DAY1)
    private Concert stubConcert(long id) {
        return stubConcert(id, FAR_FUTURE);
    }

    private CompanionRequestDto requestDto(long concertId) throws Exception {
        String json = """
                {
                    "concertId": %d,
                    "scheduleId": %d,
                    "activities": ["MEAL"],
                    "watchStyle": "NORMAL",
                    "messageToCompanion": "같이 즐겁게 봐요!"
                }
                """.formatted(concertId, ConcertFixtures.scheduleId(concertId, 1));
        return objectMapper.readValue(json, CompanionRequestDto.class);
    }

    private CompanionPost buildPost(User owner, long concertId) {
        Concert c = stubConcert(concertId);
        return CompanionPost.builder()
                .user(owner)
                .concert(c)
                .schedule(ConcertFixtures.day(c, 1))
                .activities(Set.of(CompanionActivity.MEAL))
                .watchStyle(WatchStyle.NORMAL)
                .build();
    }

    /** 관람일(DAY1)이 watchDate인 공연 */
    private Concert stubConcert(long id, LocalDate watchDate) {
        Concert c = Concert.builder().title("테스트 콘서트")
                .published(true).companionStatus(CompanionStatus.OPEN).build();
        ReflectionTestUtils.setField(c, "id", id);
        ConcertFixtures.scheduled(c, watchDate);
        return ConcertFixtures.withScheduleIds(c);
    }

    /** 관람일이 watchDate인 글 */
    private CompanionPost buildPost(User owner, long concertId, LocalDate watchDate) {
        Concert c = stubConcert(concertId, watchDate);
        return CompanionPost.builder()
                .user(owner)
                .concert(c)
                .schedule(ConcertFixtures.day(c, 1))
                .activities(Set.of(CompanionActivity.MEAL))
                .watchStyle(WatchStyle.NORMAL)
                .build();
    }

    @Test
    void 정상_요청이면_동행_프로필이_저장된다() throws Exception {
        companionService.createCompanion(1L, requestDto(10L));

        ArgumentCaptor<CompanionPost> captor = ArgumentCaptor.forClass(CompanionPost.class);
        verify(companionPostRepository).saveAndFlush(captor.capture());

        CompanionPost saved = captor.getValue();
        assertThat(saved.getUser()).isEqualTo(user);
        assertThat(saved.getConcert().getId()).isEqualTo(10L);
        assertThat(saved.getWatchDay()).isEqualTo("DAY1");
        assertThat(saved.getWatchStyle().name()).isEqualTo("NORMAL");
    }

    // 기본 프로필(관심 아티스트·성격 포함)을 마치지 않은 사용자는 동행 프로필을 만들 수 없다.
    @Test
    void 온보딩을_마치지_않은_사용자는_동행_프로필을_만들_수_없다() {
        User notOnboarded = User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId("kakao-2")
                .status(Status.ACTIVE)
                .onboardingCompleted(false)
                .build();
        when(userRepository.findById(2L)).thenReturn(Optional.of(notOnboarded));

        assertThatThrownBy(() -> companionService.createCompanion(2L, requestDto(10L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ONBOARDING_REQUIRED);
        verify(companionPostRepository, never()).saveAndFlush(any(CompanionPost.class));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void 존재하지_않는_사용자면_USER_NOT_FOUND_예외를_던진다() {
        assertThatThrownBy(() -> companionService.createCompanion(999L, requestDto(10L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    @Test
    void 존재하지_않는_콘서트면_CONCERT_NOT_FOUND_예외를_던진다() {
        assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(999L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.CONCERT_NOT_FOUND);
    }

    @Test
    void 같은_콘서트_같은_날짜에_이미_프로필이_있으면_COMPANION_POST_ALREADY_EXISTS_예외를_던진다() throws Exception {
        when(companionPostRepository.existsByUserAndSchedule_Id(any(), any()))
                .thenReturn(true);

        assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(10L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_ALREADY_EXISTS);
    }

    @Test
    void 저장_시점에_관람일_일정이_지워져_FK_위반이_나면_이_공연의_일정이_아니라는_400이다() throws Exception {
        // 사전 검사 뒤 관리자가 그 날짜를 지움 - MySQL FK 위반 메시지 형식. 중복 작성(409)과 구분한다
        when(companionPostRepository.saveAndFlush(any(CompanionPost.class)))
                .thenThrow(new DataIntegrityViolationException("Cannot add or update a child row: a foreign key constraint fails "
                        + "(`loop`.`companion_posts`, CONSTRAINT `" + CompanionPost.FK_SCHEDULE + "` FOREIGN KEY (`schedule_id`) "
                        + "REFERENCES `concert_schedules` (`id`))"));

        assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(10L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CONCERT_SCHEDULE);
    }

    @Test
    void 저장_시점의_다른_제약_위반은_바꾸지_않고_그대로_던진다() throws Exception {
        DataIntegrityViolationException other = new DataIntegrityViolationException("Column 'user_id' cannot be null");
        when(companionPostRepository.saveAndFlush(any(CompanionPost.class))).thenThrow(other);

        assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(10L))).isSameAs(other);
    }

    @Test
    void 다른_공연의_일정이나_날짜_미정_공연으로는_작성할_수_없다() throws Exception {
        // 10번 공연에 20번 공연의 일정 id로 작성
        CompanionRequestDto otherConcertSchedule = objectMapper.readValue("""
                {"concertId": 10, "scheduleId": %d, "activities": ["MEAL"], "watchStyle": "NORMAL"}
                """.formatted(ConcertFixtures.scheduleId(20L, 1)), CompanionRequestDto.class);
        assertThatThrownBy(() -> companionService.createCompanion(1L, otherConcertSchedule))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CONCERT_SCHEDULE);

        // 일정이 하나도 없는 공연(날짜 미정)
        Concert undated = Concert.builder().title("날짜 미정").published(true).companionStatus(CompanionStatus.OPEN).build();
        ReflectionTestUtils.setField(undated, "id", 30L);
        when(concertRepository.findById(30L)).thenReturn(Optional.of(undated));
        assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(30L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CONCERT_SCHEDULE);
        verify(companionPostRepository, never()).saveAndFlush(any());
    }

    @Test
    void 저장_시점에_유니크_제약_위반이_나도_COMPANION_POST_ALREADY_EXISTS_예외로_변환된다() throws Exception {
        // 사전 검사 뒤 같은 사람이 같은 관람일에 동시에 작성 - MySQL 유니크 위반 메시지 형식
        when(companionPostRepository.saveAndFlush(any(CompanionPost.class)))
                .thenThrow(new DataIntegrityViolationException(
                        "Duplicate entry '1-1001' for key 'companion_posts." + CompanionPost.UQ_USER_SCHEDULE + "'"));

        assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(10L)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_ALREADY_EXISTS);
    }

    // 공연별 동행 ON/OFF: 동행 모집 중인 공개 공연에만 동행 프로필을 등록할 수 있다.
    // 미오픈·종료 공연, 비공개 공연(저장 상태가 모집 중이어도)은 409이고 아무것도 저장·알림하지 않는다.
    @Test
    void 미오픈_종료_비공개_공연에는_동행_프로필을_등록할_수_없다() {
        Concert notOpened = Concert.builder().title("미오픈").published(true)
                .companionStatus(CompanionStatus.NOT_OPENED).build();
        Concert closed = Concert.builder().title("종료").published(true)
                .companionStatus(CompanionStatus.CLOSED).build();
        Concert unpublished = Concert.builder().title("비공개").published(false)
                .companionStatus(CompanionStatus.OPEN).build();

        for (Concert notOpen : List.of(notOpened, closed, unpublished)) {
            when(concertRepository.findById(10L)).thenReturn(Optional.of(notOpen));

            assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(10L)))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.COMPANION_NOT_OPEN);
        }
        verify(companionPostRepository, never()).saveAndFlush(any(CompanionPost.class));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    // 동행 프로필 생성 디스코드 알림: 생성에 성공하면 공연명·관람일·작성자 닉네임·하고 싶은 말을 담아 한 번 알린다.
    // 생성이 실패(중복 등)하면 알리지 않는다.
    @Test
    void 생성에_성공하면_공연명_관람일_닉네임_하고싶은말을_담은_알림_이벤트를_한번_발행한다() throws Exception {
        Concert dated = stubConcert(10L, LocalDate.of(2026, 11, 3));
        when(concertRepository.findById(10L)).thenReturn(Optional.of(dated));
        user.assignNickname("새벽베텔기우스");

        companionService.createCompanion(1L, requestDto(10L));

        ArgumentCaptor<CompanionCreatedEvent> captor = ArgumentCaptor.forClass(CompanionCreatedEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        CompanionCreatedEvent event = captor.getValue();
        assertThat(event.concertTitle()).isEqualTo("테스트 콘서트");
        assertThat(event.watchDay()).isEqualTo("DAY1");
        assertThat(event.watchDate()).isEqualTo(LocalDate.of(2026, 11, 3));
        assertThat(event.authorNickname()).isEqualTo("새벽베텔기우스");
        assertThat(event.messageToCompanion()).isEqualTo("같이 즐겁게 봐요!");
    }

    @Test
    void 이미_프로필이_있어_생성이_실패하면_알림_이벤트를_발행하지_않는다() {
        when(companionPostRepository.existsByUserAndSchedule_Id(any(), any()))
                .thenReturn(true);

        assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(10L)))
                .isInstanceOf(BusinessException.class);
        // any()만 쓰면 publishEvent(ApplicationEvent) 오버로드로 묶여 검증이 항상 통과하므로 Object 쪽을 지정한다
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void 저장_시점_중복으로_생성이_실패해도_알림_이벤트를_발행하지_않는다() {
        when(companionPostRepository.saveAndFlush(any(CompanionPost.class)))
                .thenThrow(new DataIntegrityViolationException(
                        "Duplicate entry '1-1001' for key 'companion_posts." + CompanionPost.UQ_USER_SCHEDULE + "'"));

        assertThatThrownBy(() -> companionService.createCompanion(1L, requestDto(10L)))
                .isInstanceOf(BusinessException.class);
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    // ── getWatchingCompanions ─────────────────────────────────────────────────

    private User buildUser(long id, String providerId) {
        User u = User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId(providerId)
                .status(Status.ACTIVE)
                .onboardingCompleted(true)
                .build();
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }

    private CompanionPost buildWatchingPost(User owner, Set<CompanionActivity> activities, WatchStyle watchStyle,
                                             LocalDateTime createdAt) {
        CompanionPost post = CompanionPost.builder()
                .user(owner)
                .concert(concert)
                .schedule(ConcertFixtures.day(concert, 1))
                .activities(activities)
                .watchStyle(watchStyle)
                .build();
        ReflectionTestUtils.setField(post, "createdAt", createdAt);
        return post;
    }

    @Test
    void 내_프로필이_없으면_등록일자_최신순으로_정렬된다() {
        CompanionPost older = buildWatchingPost(buildUser(2L, "kakao-2"),
                Set.of(CompanionActivity.CONCERT), WatchStyle.NORMAL, LocalDateTime.now().minusDays(1));
        CompanionPost newer = buildWatchingPost(buildUser(3L, "kakao-3"),
                Set.of(CompanionActivity.CONCERT), WatchStyle.NORMAL, LocalDateTime.now());

        when(companionPostRepository.findAll(any(Specification.class)))
                .thenReturn(List.of(older, newer));
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.empty());

        PageResponseDto<CompanionResponseDto> result = companionService.getWatchingCompanions(
                1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20));

        assertThat(result.getContent()).extracting(CompanionResponseDto::getUserId)
                .containsExactly(3L, 2L);
    }

    @Test
    void 내_프로필이_있고_공연관람_미선택이면_공통활동_많은순으로_정렬된다() {
        CompanionPost myPost = buildWatchingPost(user,
                Set.of(CompanionActivity.MEAL, CompanionActivity.PHOTO), null, LocalDateTime.now());

        CompanionPost lowMatch = buildWatchingPost(buildUser(2L, "kakao-2"),
                Set.of(CompanionActivity.CONCERT, CompanionActivity.MEAL), WatchStyle.NORMAL, LocalDateTime.now());
        CompanionPost highMatch = buildWatchingPost(buildUser(3L, "kakao-3"),
                Set.of(CompanionActivity.CONCERT, CompanionActivity.MEAL, CompanionActivity.PHOTO),
                WatchStyle.QUIET, LocalDateTime.now());

        when(companionPostRepository.findAll(any(Specification.class)))
                .thenReturn(List.of(lowMatch, highMatch));
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.of(myPost));

        PageResponseDto<CompanionResponseDto> result = companionService.getWatchingCompanions(
                1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20));

        assertThat(result.getContent()).extracting(CompanionResponseDto::getUserId)
                .containsExactly(3L, 2L);
    }

    // gender/ageGroup 필터링은 CompanionPostSpecifications를 통해 쿼리 조건으로 내려가므로
    // 실제 필터링 동작 검증은 CompanionPostRepositoryTest(@DataJpaTest)에서 확인한다.

    // ── getNotWatchingCompanions ─────────────────────────────────────────────

    @Test
    void 미관람_목록에서_내_프로필이_없으면_등록일자_최신순으로_정렬된다() {
        CompanionPost older = buildWatchingPost(buildUser(2L, "kakao-2"),
                Set.of(CompanionActivity.MEAL), null, LocalDateTime.now().minusDays(1));
        CompanionPost newer = buildWatchingPost(buildUser(3L, "kakao-3"),
                Set.of(CompanionActivity.MEAL), null, LocalDateTime.now());

        when(companionPostRepository.findAll(any(Specification.class)))
                .thenReturn(List.of(older, newer));
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.empty());

        PageResponseDto<CompanionResponseDto> result = companionService.getNotWatchingCompanions(
                1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20));

        assertThat(result.getContent()).extracting(CompanionResponseDto::getUserId)
                .containsExactly(3L, 2L);
    }

    @Test
    void 미관람_목록에서_내_프로필이_있으면_관람스타일과_무관하게_공통활동_많은순으로_정렬된다() {
        CompanionPost myPost = buildWatchingPost(user,
                Set.of(CompanionActivity.MEAL, CompanionActivity.PHOTO), null, LocalDateTime.now());

        // 관람스타일이 나와 같아도 미관람 목록에서는 정렬에 영향을 주지 않는다
        CompanionPost sameStyleLessCommon = buildWatchingPost(buildUser(2L, "kakao-2"),
                Set.of(CompanionActivity.MEAL), null, LocalDateTime.now());
        CompanionPost highMatch = buildWatchingPost(buildUser(3L, "kakao-3"),
                Set.of(CompanionActivity.MEAL, CompanionActivity.PHOTO), null, LocalDateTime.now());

        when(companionPostRepository.findAll(any(Specification.class)))
                .thenReturn(List.of(sameStyleLessCommon, highMatch));
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.of(myPost));

        PageResponseDto<CompanionResponseDto> result = companionService.getNotWatchingCompanions(
                1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20));

        assertThat(result.getContent()).extracting(CompanionResponseDto::getUserId)
                .containsExactly(3L, 2L);
    }

    // ── 목록 성격(해시태그) ───────────────────────────────────────────────────
    // 동행 프로필 목록·내 프로필 카드에 작성자 성격을 보여준다. 성격은 작성자(사용자)에 붙어 있고, 없으면 빈 목록.
    // 목록은 작성자들 성격을 한 번에 조회한다(프로필 수만큼 조회하지 않는다). 상세는 그대로.

    private UserHashtag hashtag(long id, User owner, String tag) {
        UserHashtag h = UserHashtag.builder().user(owner).tag(tag).build();
        ReflectionTestUtils.setField(h, "id", id);
        return h;
    }

    @Test
    void 동행_풀_목록의_프로필마다_그_작성자의_성격이_붙고_없으면_빈_목록이다() {
        User tagged = buildUser(2L, "k2");
        User untagged = buildUser(3L, "k3");
        Concert fes = festival();
        givenPool(null,
                post(tagged, fes, Set.of(CompanionActivity.MEAL), null, NOW),
                post(untagged, fes, Set.of(CompanionActivity.MEAL), null, NOW.minusDays(1)));
        when(userHashtagRepository.findAllByUser_IdInOrderByIdAsc(any()))
                .thenReturn(List.of(hashtag(1L, tagged, "낯가림"), hashtag(2L, tagged, "계획형")));

        List<CompanionResponseDto> content = companionService.getAllCompanions(
                1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20)).getContent();

        assertThat(content.get(0).getHashtags()).extracting(CompanionResponseDto.HashtagSummary::getTag)
                .containsExactly("낯가림", "계획형");
        assertThat(content.get(1).getHashtags()).isEmpty();
    }

    @Test
    void 동행_풀_목록은_작성자들의_성격을_한_번에_조회한다() {
        Concert fes = festival();
        givenPool(null,
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), null, NOW),
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.MEAL), null, NOW),
                post(buildUser(4L, "k4"), fes, Set.of(CompanionActivity.MEAL), null, NOW));

        companionService.getAllCompanions(1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20));

        verify(userHashtagRepository, times(1)).findAllByUser_IdInOrderByIdAsc(Set.of(2L, 3L, 4L));
    }

    @Test
    void 동행_풀_목록은_현재_페이지에_나가는_작성자의_성격만_조회한다() {
        Concert fes = festival();
        givenPool(null,
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), null, NOW),
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.MEAL), null, NOW.minusDays(1)));

        companionService.getAllCompanions(1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 1));

        verify(userHashtagRepository).findAllByUser_IdInOrderByIdAsc(Set.of(2L));
    }

    @Test
    void 내_동행_프로필에도_내_성격이_붙는다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost mine = post(user, festival(), Set.of(CompanionActivity.MEAL), null, NOW.plusDays(30));
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.of(mine));
        when(userHashtagRepository.findAllByUser_IdInOrderByIdAsc(any()))
                .thenReturn(List.of(hashtag(1L, user, "낯가림")));

        CompanionResponseDto result = companionService.getMyCompanion(1L, 10L, DAY1_OF_10);

        assertThat(result.getHashtags()).extracting(CompanionResponseDto.HashtagSummary::getTag)
                .containsExactly("낯가림");
    }

    @Test
    void 상세의_성격은_그대로_작성자_성격이다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(buildPost(user, 10L)));
        when(userHashtagRepository.findAllByUser(user)).thenReturn(List.of(hashtag(7L, user, "계획형")));

        CompanionDetailResponseDto dto = companionService.getCompanion(999L, 1L);

        assertThat(dto.getHashtags()).extracting(CompanionResponseDto.HashtagSummary::getId,
                        CompanionResponseDto.HashtagSummary::getTag)
                .containsExactly(tuple(7L, "계획형"));
    }

    // ── getAllCompanions ──────────────────────────────────────────────────────

    @Test
    void 전체_조회는_관람여부와_무관하게_등록일자_최신순으로_정렬된다() {
        CompanionPost older = buildWatchingPost(buildUser(2L, "kakao-2"),
                Set.of(CompanionActivity.MEAL), null, LocalDateTime.now().minusDays(1));
        CompanionPost newer = buildWatchingPost(buildUser(3L, "kakao-3"),
                Set.of(CompanionActivity.CONCERT), WatchStyle.NORMAL, LocalDateTime.now());

        when(companionPostRepository.findAll(any(Specification.class)))
                .thenReturn(List.of(older, newer));

        PageResponseDto<CompanionResponseDto> result = companionService.getAllCompanions(
                1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20));

        assertThat(result.getContent()).extracting(CompanionResponseDto::getUserId)
                .containsExactly(3L, 2L);
    }

    // ── 동행 풀 정렬 v2 (관람·미관람·전체 공통) ─────────────────────────────────
    // 내 동행 프로필이 있으면 ① 함께 하고 싶은 것 공통 많은 순 ② 좋아하는 아티스트 공통 많은 순
    // ③ 관람 스타일 같은 사람 먼저 ④ 최신 등록순. 관람 스타일은 페스티벌만 쓰고(단독 공연은 없음), 둘 다 고른 경우만 같다고 본다.
    // 내 프로필이 없으면 최신 등록순.

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 12, 12, 0);

    private Concert festival() {
        Concert c = Concert.builder().title("페스티벌").category(ConcertCategory.FESTIVAL)
                .published(true).companionStatus(CompanionStatus.OPEN).build();
        ReflectionTestUtils.setField(c, "id", 10L);
        return ConcertFixtures.withScheduleIds(ConcertFixtures.scheduled(c, FAR_FUTURE));
    }

    private Concert stage() {
        Concert c = Concert.builder().title("단독 공연").category(ConcertCategory.STAGE)
                .published(true).companionStatus(CompanionStatus.OPEN).build();
        ReflectionTestUtils.setField(c, "id", 10L);
        return ConcertFixtures.withScheduleIds(ConcertFixtures.scheduled(c, FAR_FUTURE));
    }

    private CompanionPost post(User owner, Concert concert, Set<CompanionActivity> activities, WatchStyle style,
                               LocalDateTime createdAt) {
        CompanionPost post = CompanionPost.builder()
                .user(owner).concert(concert).schedule(ConcertFixtures.day(concert, 1))
                .activities(activities).watchStyle(style).build();
        ReflectionTestUtils.setField(post, "createdAt", createdAt);
        return post;
    }

    private void givenPool(CompanionPost myPost, CompanionPost... others) {
        when(companionPostRepository.findAll(any(Specification.class))).thenReturn(List.of(others));
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.ofNullable(myPost));
    }

    private void givenFavoriteArtists(UserArtistId... rows) {
        when(favoriteArtistRepository.findArtistIdsByUserIdIn(any())).thenReturn(List.of(rows));
    }

    private List<Long> allOrder() {
        return companionService.getAllCompanions(1L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20))
                .getContent().stream().map(CompanionResponseDto::getUserId).toList();
    }

    @Test
    void 함께_하고_싶은_것_공통이_많으면_아티스트_공통과_관람스타일보다_먼저_온다() {
        Concert fes = festival();
        givenPool(post(user, fes, Set.of(CompanionActivity.MEAL, CompanionActivity.PHOTO), WatchStyle.QUIET, NOW),
                // 활동 공통 1, 아티스트 공통 1, 스타일 같음
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW),
                // 활동 공통 2, 아티스트 공통 0, 스타일 다름
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.MEAL, CompanionActivity.PHOTO), WatchStyle.NORMAL, NOW));
        givenFavoriteArtists(new UserArtistId(1L, 100L), new UserArtistId(2L, 100L));

        assertThat(allOrder()).containsExactly(3L, 2L);
    }

    @Test
    void 함께_하고_싶은_것_공통이_같으면_좋아하는_아티스트_공통이_많은_사람이_먼저_온다() {
        Concert fes = festival();
        givenPool(post(user, fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW),
                // 아티스트 공통 1, 스타일 같음
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW),
                // 아티스트 공통 2, 스타일 다름
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.NORMAL, NOW));
        givenFavoriteArtists(new UserArtistId(1L, 100L), new UserArtistId(1L, 200L),
                new UserArtistId(2L, 100L),
                new UserArtistId(3L, 100L), new UserArtistId(3L, 200L), new UserArtistId(3L, 300L));

        assertThat(allOrder()).containsExactly(3L, 2L);
    }

    @Test
    void 페스티벌은_활동과_아티스트_공통이_같으면_관람스타일이_같은_사람이_먼저_온다() {
        Concert fes = festival();
        givenPool(post(user, fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW),
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.NORMAL, NOW),
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW.minusDays(1)));

        assertThat(allOrder()).containsExactly(3L, 2L);
    }

    @Test
    void 페스티벌의_관람스타일_비교는_내가_공연_관람을_고르지_않아도_적용된다() {
        Concert fes = festival();
        // 함께 하고 싶은 것에 CONCERT가 없어도 페스티벌이면 관람 스타일이 있다
        givenPool(post(user, fes, Set.of(CompanionActivity.GOODS), WatchStyle.QUIET, NOW),
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.GOODS), WatchStyle.NORMAL, NOW),
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.GOODS), WatchStyle.QUIET, NOW.minusDays(1)));

        assertThat(allOrder()).containsExactly(3L, 2L);
    }

    @Test
    void 단독_공연은_관람스타일_값이_있어도_정렬에_쓰지_않고_최신순으로_넘어간다() {
        Concert stage = stage();
        givenPool(post(user, stage, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW),
                post(buildUser(2L, "k2"), stage, Set.of(CompanionActivity.MEAL), WatchStyle.NORMAL, NOW),
                post(buildUser(3L, "k3"), stage, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW.minusDays(1)));

        assertThat(allOrder()).containsExactly(2L, 3L);
    }

    @Test
    void 관람스타일이_둘_다_없으면_같은_스타일로_보지_않는다() {
        Concert fes = festival();
        // 내 스타일이 없을 때, 스타일 없는 사람이 '같은 스타일'로 앞서면 안 된다
        givenPool(post(user, fes, Set.of(CompanionActivity.MEAL), null, NOW),
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.NORMAL, NOW),
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.MEAL), null, NOW.minusDays(1)));

        assertThat(allOrder()).containsExactly(2L, 3L);
    }

    @Test
    void 모든_기준이_같으면_최신_등록순이다() {
        Concert fes = festival();
        givenPool(post(user, fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW),
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW.minusDays(1)),
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW));

        assertThat(allOrder()).containsExactly(3L, 2L);
    }

    @Test
    void 전체_목록에서_내_프로필이_없으면_공통_기준_없이_최신_등록순이다() {
        Concert fes = festival();
        givenPool(null,
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW.minusDays(1)),
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.GOODS), WatchStyle.NORMAL, NOW));
        givenFavoriteArtists(new UserArtistId(1L, 100L), new UserArtistId(2L, 100L));

        assertThat(allOrder()).containsExactly(3L, 2L);
    }

    @Test
    void 관람_미관람_전체_목록은_같은_정렬_규칙을_따른다() {
        Concert fes = festival();
        givenPool(post(user, fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW),
                post(buildUser(2L, "k2"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.NORMAL, NOW),
                post(buildUser(3L, "k3"), fes, Set.of(CompanionActivity.MEAL), WatchStyle.QUIET, NOW.minusDays(1)));
        givenFavoriteArtists(new UserArtistId(1L, 100L), new UserArtistId(2L, 100L));

        List<Long> watching = companionService.getWatchingCompanions(1L, 10L, DAY1_OF_10, null, null,
                PageRequest.of(0, 20)).getContent().stream().map(CompanionResponseDto::getUserId).toList();
        List<Long> notWatching = companionService.getNotWatchingCompanions(1L, 10L, DAY1_OF_10, null, null,
                PageRequest.of(0, 20)).getContent().stream().map(CompanionResponseDto::getUserId).toList();

        // 아티스트 공통(2번)이 스타일(3번)보다 먼저
        assertThat(allOrder()).containsExactly(2L, 3L);
        assertThat(watching).containsExactly(2L, 3L);
        assertThat(notWatching).containsExactly(2L, 3L);
    }

    @Test
    void 존재하지_않는_조회자로_전체_조회하면_USER_NOT_FOUND_예외를_던진다() {
        assertThatThrownBy(() -> companionService.getAllCompanions(
                999L, 10L, DAY1_OF_10, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    // ── getCompanion ──────────────────────────────────────────────────────────

    @Test
    void 공개_프로필은_소유자가_아니어도_조회된다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        CompanionResponseDto dto = companionService.getCompanion(999L, 1L);

        assertThat(dto.getConcertId()).isEqualTo(10L);
    }

    @Test
    void 상세조회시_작성자의_관심_아티스트_이름이_실제_데이터로_채워진다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        Artist artist = Artist.builder().name("아이유").build();
        ReflectionTestUtils.setField(artist, "id", 5L);
        FavoriteArtist favoriteArtist = FavoriteArtist.builder().user(user).artist(artist).build();
        when(favoriteArtistRepository.findAllByUser(user)).thenReturn(List.of(favoriteArtist));

        CompanionDetailResponseDto dto = (CompanionDetailResponseDto) companionService.getCompanion(999L, 1L);

        assertThat(dto.getPreferredArtistNames()).containsExactly("아이유");
    }

    // 동행 프로필에 관심 아티스트 이미지를 보여준다: 아티스트마다 PK·이름·이미지를 함께 주고, 이미지가 없으면 null.
    // 구버전 앱용 이름 목록(preferredArtistNames)도 같은 순서로 계속 내려준다.
    @Test
    void 상세조회시_작성자의_관심_아티스트_이미지가_이름과_함께_내려간다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        Artist withImage = Artist.builder().name("YOASOBI").imageUrl("https://img.example/yoasobi.jpg").build();
        ReflectionTestUtils.setField(withImage, "id", 3L);
        Artist withoutImage = Artist.builder().name("Vaundy").build();
        ReflectionTestUtils.setField(withoutImage, "id", 7L);
        when(favoriteArtistRepository.findAllByUser(user)).thenReturn(List.of(
                FavoriteArtist.builder().user(user).artist(withImage).build(),
                FavoriteArtist.builder().user(user).artist(withoutImage).build()));

        CompanionDetailResponseDto dto = (CompanionDetailResponseDto) companionService.getCompanion(999L, 1L);

        assertThat(dto.getPreferredArtists())
                .extracting(CompanionDetailResponseDto.PreferredArtist::getArtistId,
                        CompanionDetailResponseDto.PreferredArtist::getName,
                        CompanionDetailResponseDto.PreferredArtist::getImageUrl)
                .containsExactly(
                        tuple(3L, "YOASOBI", "https://img.example/yoasobi.jpg"),
                        tuple(7L, "Vaundy", null));
        assertThat(dto.getPreferredArtistNames()).containsExactly("YOASOBI", "Vaundy");
    }

    @Test
    void 관심_아티스트가_없으면_빈_목록을_반환한다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));
        when(favoriteArtistRepository.findAllByUser(user)).thenReturn(List.of());

        CompanionDetailResponseDto dto = (CompanionDetailResponseDto) companionService.getCompanion(999L, 1L);

        assertThat(dto.getPreferredArtistNames()).isEmpty();
        assertThat(dto.getPreferredArtists()).isEmpty();
    }

    @Test
    void 비공개_프로필은_소유자_본인은_조회할_수_있다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        post.toggleVisible(false);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        CompanionResponseDto dto = companionService.getCompanion(1L, 1L);

        assertThat(dto.getConcertId()).isEqualTo(10L);
    }

    @Test
    void 비공개_프로필은_소유자가_아니면_FORBIDDEN_예외를_던진다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        post.toggleVisible(false);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        assertThatThrownBy(() -> companionService.getCompanion(2L, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void 작성자와_차단_관계가_있으면_BLOCKED_USER_예외를_던진다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));
        when(blockRepository.existsBlockBetween(2L, List.of(1L))).thenReturn(true);

        assertThatThrownBy(() -> companionService.getCompanion(2L, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.BLOCKED_USER);
    }

    @Test
    void 본인_프로필_조회시에는_차단_여부를_확인하지_않는다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        CompanionResponseDto dto = companionService.getCompanion(1L, 1L);

        assertThat(dto.getConcertId()).isEqualTo(10L);
        verify(blockRepository, never()).existsBlockBetween(any(), any());
    }

    @Test
    void 존재하지_않는_프로필을_조회하면_COMPANION_POST_NOT_FOUND_예외를_던진다() {
        when(companionPostRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companionService.getCompanion(1L, 999L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_NOT_FOUND);
    }

    @Test
    void 작성자가_탈퇴한_프로필을_조회하면_WITHDRAWN_USER_예외를_던진다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        ReflectionTestUtils.setField(user, "status", Status.WITHDRAWN);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        assertThatThrownBy(() -> companionService.getCompanion(2L, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.WITHDRAWN_USER);
    }

    @Test
    void 관람일이_지난_프로필을_상세조회하면_삭제된_것과_동일하게_COMPANION_POST_NOT_FOUND_예외를_던진다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L, LocalDate.now().minusDays(2));
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        assertThatThrownBy(() -> companionService.getCompanion(2L, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_NOT_FOUND);
    }

    // ── updateCompanion ───────────────────────────────────────────────────────
    // 수정 요청에는 공연·관람일이 없다(CompanionUpdateRequestDto) - 작성 후 관람일은 바꾸지 않는다

    private CompanionUpdateRequestDto updateDto() throws Exception {
        return objectMapper.readValue("""
                {"activities": ["MEAL"], "watchStyle": "NORMAL", "messageToCompanion": "같이 즐겁게 봐요!"}
                """, CompanionUpdateRequestDto.class);
    }

    @Test
    void 소유자는_프로필을_수정할_수_있다() throws Exception {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        CompanionResponseDto dto = companionService.updateCompanion(1L, 1L, updateDto());

        assertThat(post.getMessageToCompanion()).isEqualTo("같이 즐겁게 봐요!");
        assertThat(dto.getConcertId()).isEqualTo(10L);
    }

    @Test
    void 프로필_수정시_콘서트나_관람일은_바뀌지_않는다() throws Exception {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        companionService.updateCompanion(1L, 1L, updateDto());

        assertThat(post.getConcert().getId()).isEqualTo(10L);
        assertThat(post.getSchedule().getId()).isEqualTo(DAY1_OF_10);
        assertThat(post.getWatchDay()).isEqualTo("DAY1");
    }

    @Test
    void 소유자가_아니면_프로필_수정시_FORBIDDEN_예외를_던진다() throws Exception {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        assertThatThrownBy(() -> companionService.updateCompanion(2L, 1L, updateDto()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void 존재하지_않는_프로필을_수정하면_COMPANION_POST_NOT_FOUND_예외를_던진다() throws Exception {
        when(companionPostRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companionService.updateCompanion(1L, 999L, updateDto()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_NOT_FOUND);
    }

    // ── updateVisibility ──────────────────────────────────────────────────────

    @Test
    void 소유자는_공개_여부를_변경할_수_있다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        companionService.updateVisibility(1L, 1L, false);

        assertThat(post.isVisible()).isFalse();
    }

    @Test
    void 소유자가_아니면_공개_여부_변경시_FORBIDDEN_예외를_던진다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        assertThatThrownBy(() -> companionService.updateVisibility(2L, 1L, false))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void 존재하지_않는_프로필의_공개_여부를_변경하면_COMPANION_POST_NOT_FOUND_예외를_던진다() {
        when(companionPostRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companionService.updateVisibility(1L, 999L, false))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_NOT_FOUND);
    }

    // ── getMyCompanions ───────────────────────────────────────────────────────

    @Test
    void 내_동행_프로필_목록을_조회한다() {
        when(companionPostRepository.findAllByUser(user))
                .thenReturn(List.of(buildPost(user, 10L), buildPost(user, 20L)));

        List<CompanionResponseDto> result = companionService.getMyCompanions(1L);

        assertThat(result).hasSize(2)
                .extracting(CompanionResponseDto::getConcertId)
                .containsExactlyInAnyOrder(10L, 20L);
    }

    @Test
    void 등록한_동행_프로필이_없으면_빈_배열을_반환한다() {
        when(companionPostRepository.findAllByUser(user)).thenReturn(List.of());

        List<CompanionResponseDto> result = companionService.getMyCompanions(1L);

        assertThat(result).isEmpty();
    }

    @Test
    void 존재하지_않는_사용자의_동행_프로필을_조회하면_USER_NOT_FOUND_예외를_던진다() {
        assertThatThrownBy(() -> companionService.getMyCompanions(999L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    @Test
    void 관람일이_지난_프로필은_내_동행_프로필_목록에서_제외된다() {
        CompanionPost active = buildPost(user, 10L, LocalDate.now().plusDays(1));
        CompanionPost expired = buildPost(user, 20L, LocalDate.now().minusDays(2));
        when(companionPostRepository.findAllByUser(user)).thenReturn(List.of(active, expired));

        List<CompanionResponseDto> result = companionService.getMyCompanions(1L);

        assertThat(result).extracting(CompanionResponseDto::getConcertId).containsExactly(10L);
    }

    @Test
    void 등록한_프로필이_전부_관람일이_지났으면_빈_배열을_반환한다() {
        CompanionPost expired = buildPost(user, 10L, LocalDate.now().minusDays(2));
        when(companionPostRepository.findAllByUser(user)).thenReturn(List.of(expired));

        List<CompanionResponseDto> result = companionService.getMyCompanions(1L);

        assertThat(result).isEmpty();
    }

    // ── getMyCompanion ────────────────────────────────────────────────────────

    @Test
    void 콘서트와_관람일로_내_프로필을_조회한다() {
        CompanionPost post = buildPost(user, 10L, LocalDate.now().plusDays(1));
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.of(post));

        CompanionResponseDto dto = companionService.getMyCompanion(1L, 10L, DAY1_OF_10);

        assertThat(dto.getConcertId()).isEqualTo(10L);
    }

    @Test
    void 관람일이_지난_내_프로필을_조회하면_null을_반환한다() {
        CompanionPost post = buildPost(user, 10L, LocalDate.now().minusDays(2));
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.of(post));

        CompanionResponseDto dto = companionService.getMyCompanion(1L, 10L, DAY1_OF_10);

        assertThat(dto).isNull();
    }

    @Test
    void 등록한_적_없는_내_프로필을_조회하면_null을_반환한다() {
        when(companionPostRepository.findByUser_IdAndSchedule_Id(1L, DAY1_OF_10))
                .thenReturn(Optional.empty());

        CompanionResponseDto dto = companionService.getMyCompanion(1L, 10L, DAY1_OF_10);

        assertThat(dto).isNull();
    }

    // ── deleteCompanion ───────────────────────────────────────────────────────

    @Test
    void 소유자는_프로필을_삭제할_수_있다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        companionService.deleteCompanion(1L, 1L);

        verify(companionPostRepository).delete(post);
    }

    @Test
    void 소유자가_아니면_프로필_삭제시_FORBIDDEN_예외를_던진다() {
        ReflectionTestUtils.setField(user, "id", 1L);
        CompanionPost post = buildPost(user, 10L);
        when(companionPostRepository.findById(1L)).thenReturn(Optional.of(post));

        assertThatThrownBy(() -> companionService.deleteCompanion(2L, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void 존재하지_않는_프로필을_삭제하면_COMPANION_POST_NOT_FOUND_예외를_던진다() {
        when(companionPostRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companionService.deleteCompanion(1L, 999L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_NOT_FOUND);
    }

    // ── existsMyCompanion ─────────────────────────────────────────────────────

    @Test
    void 대상_프로필과_같은_콘서트_날짜에_내_프로필이_있으면_true를_반환한다() {
        User otherUser = User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId("kakao-2")
                .status(Status.ACTIVE)
                .onboardingCompleted(true)
                .build();
        CompanionPost targetPost = buildPost(otherUser, 10L);
        when(companionPostRepository.findById(2L)).thenReturn(Optional.of(targetPost));
        when(companionPostRepository.existsByUserAndSchedule_Id(user, DAY1_OF_10))
                .thenReturn(true);

        assertThat(companionService.existsMyCompanion(1L, 2L)).isTrue();
    }

    @Test
    void 대상_프로필과_같은_콘서트_날짜에_내_프로필이_없으면_false를_반환한다() {
        CompanionPost targetPost = buildPost(user, 10L);
        when(companionPostRepository.findById(2L)).thenReturn(Optional.of(targetPost));
        when(companionPostRepository.existsByUserAndSchedule_Id(user, DAY1_OF_10))
                .thenReturn(false);

        assertThat(companionService.existsMyCompanion(1L, 2L)).isFalse();
    }

    @Test
    void 존재하지_않는_대상_프로필로_확인하면_COMPANION_POST_NOT_FOUND_예외를_던진다() {
        when(companionPostRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companionService.existsMyCompanion(1L, 999L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.COMPANION_POST_NOT_FOUND);
    }

    @Test
    void 존재하지_않는_사용자로_확인하면_USER_NOT_FOUND_예외를_던진다() {
        CompanionPost targetPost = buildPost(user, 10L);
        when(companionPostRepository.findById(2L)).thenReturn(Optional.of(targetPost));

        assertThatThrownBy(() -> companionService.existsMyCompanion(999L, 2L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    // ── countVisibleCompanions ────────────────────────────────────────────────
    // 필터 조합 자체(비공개/차단/탈퇴/동성공개)의 정확성은 CompanionPostRepositoryTest(@DataJpaTest)에서 검증한다.
    // 여기서는 이 메서드가 "조회자 기준으로 필터링된 리포지토리 카운트를 그대로 반환한다"는 위임 계약만 확인한다.

    @Test
    void 존재하지_않는_조회자로_카운트하면_USER_NOT_FOUND_예외를_던진다() {
        assertThatThrownBy(() -> companionService.countVisibleCompanions(10L, 999L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    @Test
    void 조회자_기준으로_필터링된_리포지토리_카운트를_그대로_반환한다() {
        when(companionPostRepository.count(any(Specification.class))).thenReturn(7L);

        long count = companionService.countVisibleCompanions(10L, 1L);

        assertThat(count).isEqualTo(7L);
    }
}