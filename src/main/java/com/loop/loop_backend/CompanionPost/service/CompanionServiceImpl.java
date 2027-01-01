package com.loop.loop_backend.CompanionPost.service;

import com.loop.loop_backend.Block.repository.BlockRepository;
import com.loop.loop_backend.CompanionHeart.repository.CompanionHeartRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.domain.WatchStyle;
import com.loop.loop_backend.CompanionPost.dto.CompanionDetailResponseDto;
import com.loop.loop_backend.CompanionPost.dto.CompanionRequestDto;
import com.loop.loop_backend.CompanionPost.dto.CompanionResponseDto;
import com.loop.loop_backend.CompanionPost.dto.CompanionResponseDto.HashtagSummary;
import com.loop.loop_backend.CompanionPost.dto.CompanionUpdateRequestDto;
import com.loop.loop_backend.CompanionPost.event.CompanionCreatedEvent;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostSpecifications;
import com.loop.loop_backend.Concert.domain.CompanionStatus;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.FavoriteArtist.repository.FavoriteArtistRepository;
import com.loop.loop_backend.FavoriteArtist.repository.UserArtistId;
import com.loop.loop_backend.HashTag.repository.UserHashtagRepository;
import com.loop.loop_backend.User.domain.AgeGroup;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.common.dto.PageResponseDto;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ConstraintViolations;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.common.time.ExpiryCutoff;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CompanionServiceImpl implements CompanionService {

    private static final ZoneId ZONE_KST = ZoneId.of("Asia/Seoul");

    private final CompanionPostRepository companionPostRepository;
    private final UserRepository userRepository;
    private final ConcertRepository concertRepository;
    private final UserHashtagRepository userHashtagRepository;
    private final FavoriteArtistRepository favoriteArtistRepository;
    private final BlockRepository blockRepository;
    private final CompanionHeartRepository companionHeartRepository;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional
    public void createCompanion(Long userId, CompanionRequestDto requestDto) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        // 기본 프로필(관심 아티스트·성격 포함)을 마치지 않은 유저는 동행 프로필을 만들 수 없다. 화면 이동은 프론트가 한다
        if (!user.isOnboardingCompleted()) {
            throw new BusinessException(ErrorCode.ONBOARDING_REQUIRED);
        }

        Concert concert = concertRepository.findById(requestDto.getConcertId())
                .orElseThrow(() -> new BusinessException(ErrorCode.CONCERT_NOT_FOUND));

        // 미오픈·종료·비공개 공연은 화면에서 진입을 막지만, 구버전 앱 등으로 들어와도 숨겨진 글이 쌓이지 않게 서버에서도 막는다.
        // 수정·삭제·하트·채팅은 막지 않는다(종료 공연의 내 프로필은 삭제할 수 있어야 한다)
        if (concert.companionStatusForUsers() != CompanionStatus.OPEN) {
            throw new BusinessException(ErrorCode.COMPANION_NOT_OPEN);
        }

        // 관람일은 이 공연의 일정 중 하나. 다른 공연의 일정·없는 일정·날짜 미정 공연(일정 없음)은 400
        ConcertSchedule schedule = concert.findSchedule(requestDto.getScheduleId())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_CONCERT_SCHEDULE));

        if (companionPostRepository.existsByUserAndSchedule_Id(user, schedule.getId())) {
            throw new BusinessException(ErrorCode.COMPANION_POST_ALREADY_EXISTS);
        }

        CompanionPost post = CompanionPost.builder()
                .user(user)
                .concert(concert)
                .schedule(schedule)
                .activities(requestDto.getActivities())
                .watchStyle(requestDto.getWatchStyle())
                .messageToCompanion(requestDto.getMessageToCompanion())
                .sameGenderOnly(requestDto.isSameGenderOnly())
                .build();
        try {
            companionPostRepository.saveAndFlush(post);
        } catch (DataIntegrityViolationException e) {
            // 사전 검사와 저장 사이의 동시 요청 - DB 제약이 최종 방어선. 어느 제약인지로 응답을 나눈다
            if (ConstraintViolations.violated(e, CompanionPost.UQ_USER_SCHEDULE)) {
                throw new BusinessException(ErrorCode.COMPANION_POST_ALREADY_EXISTS); // 같은 관람일에 동시에 두 번 작성
            }
            if (ConstraintViolations.violated(e, CompanionPost.FK_SCHEDULE)) {
                throw new BusinessException(ErrorCode.INVALID_CONCERT_SCHEDULE);     // 그사이 관리자가 그 날짜를 지움
            }
            throw e;
        }

        // 디스코드 동행 채널 알림 - 커밋 뒤에만 나간다(CompanionDiscordNotificationListener)
        eventPublisher.publishEvent(new CompanionCreatedEvent(post.getId(), concert.getTitle(),
                post.getWatchDay(), post.getWatchDate(), user.getNickname(), post.getMessageToCompanion()));
    }

    @Override
    public PageResponseDto<CompanionResponseDto> getWatchingCompanions(Long userId, Long concertId, Long scheduleId,
                                                                        Gender gender, List<AgeGroup> ageGroups, Pageable pageable) {
        Gender viewerGender = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND))
                .getGender();

        Specification<CompanionPost> spec = Specification.allOf(
                CompanionPostSpecifications.concertIdEquals(concertId),
                CompanionPostSpecifications.scheduleIdEquals(scheduleId),
                CompanionPostSpecifications.hasActivity(CompanionActivity.CONCERT),
                visibleToViewer(userId, viewerGender),
                CompanionPostSpecifications.authorGenderEquals(gender),
                CompanionPostSpecifications.ageGroupIn(ageGroups));

        List<CompanionPost> filtered = companionPostRepository.findAll(spec);
        return paginate(userId, filtered, matchComparator(userId, findMyPost(userId, concertId, scheduleId), filtered), pageable);
    }

    @Override
    public PageResponseDto<CompanionResponseDto> getNotWatchingCompanions(Long userId, Long concertId, Long scheduleId,
                                                                           Gender gender, List<AgeGroup> ageGroups, Pageable pageable) {
        Gender viewerGender = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND))
                .getGender();

        Specification<CompanionPost> spec = Specification.allOf(
                CompanionPostSpecifications.concertIdEquals(concertId),
                CompanionPostSpecifications.scheduleIdEquals(scheduleId),
                CompanionPostSpecifications.doesNotHaveActivity(CompanionActivity.CONCERT),
                visibleToViewer(userId, viewerGender),
                CompanionPostSpecifications.authorGenderEquals(gender),
                CompanionPostSpecifications.ageGroupIn(ageGroups));

        List<CompanionPost> filtered = companionPostRepository.findAll(spec);
        return paginate(userId, filtered, matchComparator(userId, findMyPost(userId, concertId, scheduleId), filtered), pageable);
    }

    @Override
    public PageResponseDto<CompanionResponseDto> getAllCompanions(Long userId, Long concertId, Long scheduleId,
                                                                    Gender gender, List<AgeGroup> ageGroups, Pageable pageable) {
        Gender viewerGender = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND))
                .getGender();

        // v2 동행 풀 목록: 작성자는 모두 공연을 보므로 공연 관람(CONCERT) 여부로 나누지 않는다
        Specification<CompanionPost> spec = Specification.allOf(
                CompanionPostSpecifications.concertIdEquals(concertId),
                CompanionPostSpecifications.scheduleIdEquals(scheduleId),
                visibleToViewer(userId, viewerGender),
                CompanionPostSpecifications.authorGenderEquals(gender),
                CompanionPostSpecifications.ageGroupIn(ageGroups));

        List<CompanionPost> filtered = companionPostRepository.findAll(spec);
        return paginate(userId, filtered, matchComparator(userId, findMyPost(userId, concertId, scheduleId), filtered), pageable);
    }

    private CompanionPost findMyPost(Long userId, Long concertId, Long scheduleId) {
        return companionPostRepository.findByUser_IdAndSchedule_Id(userId, scheduleId)
                .filter(post -> post.getConcert().getId().equals(concertId))
                .orElse(null);
    }

    // 조회자가 대상 프로필을 볼 수 있는지를 결정하는 공통 신원 기반 필터 (매칭 목록 전용 - 본인 글은 매칭 상대가 아니므로 제외)
    private Specification<CompanionPost> visibleToViewer(Long userId, Gender viewerGender) {
        return Specification.allOf(
                CompanionPostSpecifications.userIdNotEquals(userId),
                CompanionPostSpecifications.isVisible(),
                CompanionPostSpecifications.authorNotWithdrawn(),
                CompanionPostSpecifications.hasNoBlockRelationWith(userId),
                CompanionPostSpecifications.respectsSameGenderOnly(viewerGender),
                CompanionPostSpecifications.watchDayNotExpired(ExpiryCutoff.cutoffDate()));
    }

    @Override
    public long countVisibleCompanions(Long concertId, Long userId) {
        Gender viewerGender = viewerGenderOf(userId);
        return companionPostRepository.count(Specification
                .allOf(CompanionPostSpecifications.concertIdEquals(concertId))
                .and(countableByViewerSpec(userId, viewerGender)));
    }

    @Override
    public Map<Long, Long> countVisibleCompanionsByConcert(Collection<Long> concertIds, Long userId) {
        // 콘서트 목록이 비면 조회할 것도 없다. userRepository 조회를 건너뛰어 단건 경로와 부수효과를 맞춘다.
        if (concertIds.isEmpty()) {
            return Map.of();
        }
        Gender viewerGender = viewerGenderOf(userId);

        // 단건 countVisibleCompanions 와 같은 Specification 을 그대로 재사용하고, concertId 조건만
        // = 에서 IN 으로 바꿔 GROUP BY 로 한 번에 센다. 필터 판정 로직은 양쪽이 항상 동일하다.
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<CompanionPost> root = query.from(CompanionPost.class);
        Path<Long> concertId = root.get("concert").get("id");

        query.multiselect(concertId, cb.count(root))
                .where(cb.and(
                        concertId.in(concertIds),
                        countableByViewerSpec(userId, viewerGender).toPredicate(root, query, cb)))
                .groupBy(concertId);

        return entityManager.createQuery(query).getResultList().stream()
                .collect(Collectors.toMap(t -> t.get(0, Long.class), t -> t.get(1, Long.class)));
    }

    private Gender viewerGenderOf(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND))
                .getGender();
    }

    // 목록(visibleToViewer)과 달리 본인 글도 포함해서 셈 - 단, isVisible/authorNotWithdrawn/watchDayNotExpired는 그대로 적용되고,
    // hasNoBlockRelationWith·respectsSameGenderOnly는 본인 글에는 항상 자명하게 통과한다(자기 자신과는 차단·이성공개제한이 성립하지 않음)
    private Specification<CompanionPost> countableByViewerSpec(Long userId, Gender viewerGender) {
        return Specification.allOf(
                CompanionPostSpecifications.isVisible(),
                CompanionPostSpecifications.authorNotWithdrawn(),
                CompanionPostSpecifications.hasNoBlockRelationWith(userId),
                CompanionPostSpecifications.respectsSameGenderOnly(viewerGender),
                CompanionPostSpecifications.watchDayNotExpired(ExpiryCutoff.cutoffDate()));
    }

    /**
     * 동행 풀 정렬(v2, 관람·미관람·전체 공통). 내 프로필 기준으로
     * 1) 함께 하고 싶은 것 공통 많은 순 2) 좋아하는 아티스트 공통 많은 순 3) 관람 스타일 같은 사람 먼저 4) 최신 등록순.
     * 내 프로필이 없으면 비교할 기준이 없어 최신 등록순(v1과 동일).
     * 페이지를 자르기 전 전체에 적용하므로, 관심 아티스트는 작성자 전체 것을 쿼리 한 번으로 가져온다.
     */
    private Comparator<CompanionPost> matchComparator(Long userId, CompanionPost myPost, List<CompanionPost> posts) {
        Comparator<CompanionPost> latest = Comparator.comparing(CompanionPost::getCreatedAt, Comparator.reverseOrder());
        if (myPost == null) {
            return latest;
        }

        Set<CompanionActivity> myActivities = myPost.getActivities();
        Map<Long, Set<Long>> artistIdsByUser = favoriteArtistIdsByUser(userId, posts);
        Set<Long> myArtistIds = artistIdsByUser.getOrDefault(userId, Set.of());
        // 관람 스타일은 페스티벌만 쓴다(단독 공연은 좌석이 따로라 같이 볼 수 없어 없음). 목록은 한 공연의 프로필만 모으므로 유형이 모두 같다
        boolean compareStyle = myPost.getConcert().isFestival();
        WatchStyle myStyle = myPost.getWatchStyle();

        return Comparator
                .<CompanionPost>comparingInt(post -> -commonCount(post.getActivities(), myActivities))
                .thenComparingInt(post -> -commonCount(
                        artistIdsByUser.getOrDefault(post.getUser().getId(), Set.of()), myArtistIds))
                .thenComparingInt(post -> compareStyle && sameStyle(post.getWatchStyle(), myStyle) ? 0 : 1)
                .thenComparing(latest);
    }

    /** 조회자와 작성자들의 관심 아티스트 ID를 사용자별로 묶는다. */
    private Map<Long, Set<Long>> favoriteArtistIdsByUser(Long userId, List<CompanionPost> posts) {
        Set<Long> userIds = posts.stream().map(post -> post.getUser().getId())
                .collect(Collectors.toCollection(HashSet::new));
        userIds.add(userId);
        return favoriteArtistRepository.findArtistIdsByUserIdIn(userIds).stream()
                .collect(Collectors.groupingBy(UserArtistId::userId,
                        Collectors.mapping(UserArtistId::artistId, Collectors.toSet())));
    }

    // 둘 다 고른 경우만 같다고 본다 - 스타일이 없는 프로필끼리(null == null) 같은 스타일로 묶이면 안 된다
    private boolean sameStyle(WatchStyle a, WatchStyle b) {
        return a != null && a == b;
    }

    private <T> int commonCount(Set<T> a, Set<T> b) {
        return (int) a.stream().filter(b::contains).count();
    }

    private PageResponseDto<CompanionResponseDto> paginate(Long userId, List<CompanionPost> posts,
                                                            Comparator<CompanionPost> comparator, Pageable pageable) {
        List<CompanionPost> sorted = posts.stream().sorted(comparator).toList();

        int start = Math.min((int) pageable.getOffset(), sorted.size());
        int end = Math.min(start + pageable.getPageSize(), sorted.size());
        List<CompanionPost> pageItems = sorted.subList(start, end);

        List<Long> pageItemIds = pageItems.stream().map(CompanionPost::getId).toList();
        Set<Long> heartedIds = pageItemIds.isEmpty()
                ? Collections.emptySet()
                : companionHeartRepository.findHeartedCompanionPostIds(userId, pageItemIds);

        // 성격은 페이지에 나가는 작성자 것만 읽는다(정렬은 전체, 표시는 페이지)
        Map<Long, List<HashtagSummary>> hashtags = hashtagsByAuthor(pageItems);
        List<CompanionResponseDto> content = pageItems.stream()
                .map(post -> new CompanionResponseDto(post, heartedIds.contains(post.getId()),
                        hashtags.getOrDefault(post.getUser().getId(), List.of())))
                .toList();

        return new PageResponseDto<>(content, sorted.size(), end < sorted.size());
    }

    // 작성자들의 성격을 쿼리 한 번으로 가져와 작성자별로 묶는다 - 프로필마다 조회하면 목록 길이만큼 쿼리가 늘어난다(N+1)
    private Map<Long, List<HashtagSummary>> hashtagsByAuthor(List<CompanionPost> posts) {
        if (posts.isEmpty()) {
            return Map.of();
        }
        Set<Long> authorIds = posts.stream().map(post -> post.getUser().getId()).collect(Collectors.toSet());
        return HashtagSummary.groupByUser(userHashtagRepository.findAllByUser_IdInOrderByIdAsc(authorIds));
    }

    @Override
    public CompanionDetailResponseDto getCompanion(Long userId, Long companionId) {
        CompanionPost post = companionPostRepository.findById(companionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMPANION_POST_NOT_FOUND));

        // 관람일이 지난 프로필은 삭제된 것과 동일하게 취급 (채팅방의 프로필 조회 링크 포함)
        if (post.isExpired(LocalDateTime.now(ZONE_KST))) {
            throw new BusinessException(ErrorCode.COMPANION_POST_NOT_FOUND);
        }

        Long authorId = post.getUser().getId();

        if (post.getUser().getStatus() == Status.WITHDRAWN) {
            throw new BusinessException(ErrorCode.WITHDRAWN_USER);
        }

        if (!userId.equals(authorId) && blockRepository.existsBlockBetween(userId, List.of(authorId))) {
            throw new BusinessException(ErrorCode.BLOCKED_USER);
        }

        if (!post.isVisible() && !userId.equals(authorId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }

        List<HashtagSummary> hashtags = userHashtagRepository.findAllByUser(post.getUser())
                .stream()
                .map(tag -> new HashtagSummary(tag.getId(), tag.getTag()))
                .toList();

        List<CompanionDetailResponseDto.PreferredArtist> preferredArtists = favoriteArtistRepository.findAllByUser(post.getUser())
                .stream()
                .map(fa -> new CompanionDetailResponseDto.PreferredArtist(
                        fa.getArtist().getId(), fa.getArtist().getName(), fa.getArtist().getImageUrl()))
                .toList();

        boolean isHearted = companionHeartRepository.existsByUser_IdAndCompanionPost_Id(userId, companionId);

        return new CompanionDetailResponseDto(post, hashtags, preferredArtists, isHearted);
    }

    @Override
    @Transactional
    public CompanionResponseDto updateCompanion(Long userId, Long companionId, CompanionUpdateRequestDto requestDto) {
        CompanionPost post = companionPostRepository.findById(companionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMPANION_POST_NOT_FOUND));

        if (!post.getUser().getId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }

        post.update(requestDto.getActivities(), requestDto.getWatchStyle(), requestDto.getMessageToCompanion(),
                requestDto.isSameGenderOnly());

        // 본인 글이라 하트 자체가 불가능하므로 항상 false
        return new CompanionResponseDto(post, false, hashtagsByAuthor(List.of(post)).getOrDefault(userId, List.of()));
    }

    @Override
    @Transactional
    public void updateVisibility(Long userId, Long companionId, boolean visible) {
        CompanionPost post = companionPostRepository.findById(companionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMPANION_POST_NOT_FOUND));

        if (!post.getUser().getId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }

        post.toggleVisible(visible);
    }

    @Override
    public List<CompanionResponseDto> getMyCompanions(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        LocalDateTime now = LocalDateTime.now(ZONE_KST);
        List<CompanionPost> posts = companionPostRepository.findAllByUser(user).stream()
                .filter(post -> !post.isExpired(now))
                .toList();

        // 등록한 프로필이 없는 것도 정상 상태 - 목록 조회는 비어있어도 에러가 아니라 200 + 빈 배열이 REST 관례
        // 본인 글이라 하트 자체가 불가능하므로 항상 false
        List<HashtagSummary> myHashtags = hashtagsByAuthor(posts).getOrDefault(userId, List.of());
        return posts.stream()
                .map(post -> new CompanionResponseDto(post, false, myHashtags))
                .toList();
    }

    @Override
    public CompanionResponseDto getMyCompanion(Long userId, Long concertId, Long scheduleId) {
        CompanionPost post = findMyPost(userId, concertId, scheduleId);

        // 프로필 미등록은 에러가 아니라 정상 상태(목록 조회 화면에서 흔히 조회됨) - null 반환
        if (post == null || post.isExpired(LocalDateTime.now(ZONE_KST))) {
            return null;
        }

        // 본인 글이라 하트 자체가 불가능하므로 항상 false
        return new CompanionResponseDto(post, false, hashtagsByAuthor(List.of(post)).getOrDefault(userId, List.of()));
    }

    @Override
    @Transactional
    public void deleteCompanion(Long userId, Long companionId) {
        CompanionPost post = companionPostRepository.findById(companionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMPANION_POST_NOT_FOUND));

        if (!post.getUser().getId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }

        companionPostRepository.delete(post);
    }

    @Override
    public boolean existsMyCompanion(Long userId, Long companionId) {
        CompanionPost target = companionPostRepository.findById(companionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMPANION_POST_NOT_FOUND));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        return companionPostRepository.existsByUserAndSchedule_Id(user, target.getSchedule().getId());
    }
}