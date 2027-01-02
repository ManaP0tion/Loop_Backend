package com.loop.loop_backend.Concert.repository;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Chat.repository.ChatRoomRepository;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.Concert.service.ConcertDeletionService;
import com.loop.loop_backend.ConcertImport.repository.ConcertImportRepository;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.support.ConcertFixtures;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
class ConcertRepositoryTest {

    @Autowired
    private ConcertRepository concertRepository;

    @Autowired
    private EntityManager entityManager;

    // 공연 삭제 회귀 테스트가 공통 삭제 로직을 만들 때 쓴다
    @Autowired private CompanionPostRepository companionPostRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ConcertImportRepository concertImportRepository;

    private Concert persistConcert(String title, LocalDate startDate, LocalDate endDate) {
        return persistConcert(title, startDate, endDate, ConcertCategory.STAGE);
    }

    private Concert persistConcert(String title, LocalDate startDate, LocalDate endDate, ConcertCategory category) {
        return persistConcert(title, startDate, endDate, category, null);
    }

    private Concert persistConcert(String title, LocalDate startDate, LocalDate endDate,
                                    ConcertCategory category, Artist artist) {
        Concert concert = ConcertFixtures.period(Concert.builder()
                .title(title)
                .category(category)
                .artist(artist)
                .build(), startDate, endDate);
        entityManager.persist(concert);
        return concert;
    }

    private Artist persistArtist(String name, String baseName, String nameKo, String nameAlias) {
        Artist artist = Artist.builder()
                .name(name)
                .baseName(baseName)
                .nameKo(nameKo)
                .nameAlias(nameAlias)
                .autoFetchConcerts(false)
                .nationality(Nationality.JP)
                .build();
        entityManager.persist(artist);
        return artist;
    }

    private User persistUser(String providerId) {
        User user = User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId(providerId)
                .status(Status.ACTIVE)
                .onboardingCompleted(true)
                .build();
        user.completeOnboarding(providerId, LocalDate.now().minusYears(25), Gender.MALE);
        entityManager.persist(user);
        return user;
    }

    // 콘서트 삭제 -> companion_posts(ON DELETE CASCADE)까지는 됐지만, companion_post_activities에
    // cascade가 없어서 FK 위반으로 삭제 자체가 실패하던 버그의 회귀 테스트.
    @Test
    void 콘서트를_삭제하면_동행글과_activities_컬렉션까지_함께_삭제된다() {
        User user = persistUser("cUser");
        Concert concert = persistConcert("삭제될 공연", LocalDate.now().plusDays(1), LocalDate.now().plusDays(1));

        CompanionPost post = CompanionPost.builder()
                .user(user)
                .concert(concert)
                .schedule(ConcertFixtures.day(concert, 1))
                .activities(Set.of(CompanionActivity.MEAL, CompanionActivity.PHOTO))
                .build();
        entityManager.persist(post);
        entityManager.flush();
        Long postId = post.getId();

        // 예전엔 이 flush()에서 companion_post_activities FK 위반(ConstraintViolationException)이 발생했다.
        // 공연 삭제는 공통 삭제 로직으로 한다 - 동행글을 일정보다 먼저 지워야 일정 FK에 걸리지 않는다
        new ConcertDeletionService(concertRepository, companionPostRepository, performanceRepository,
                chatRoomRepository, concertImportRepository).delete(concert.getId());
        entityManager.flush();

        assertThat(concertRepository.findById(concert.getId())).isEmpty();

        Number activityCount = (Number) entityManager.createNativeQuery(
                        "SELECT COUNT(*) FROM companion_post_activities WHERE companion_post_id = :postId")
                .setParameter("postId", postId)
                .getSingleResult();
        assertThat(activityCount.longValue()).isZero();
    }

    // ===== findUpcomingOrUndatedByCategories (section 예정 공연 조회) =====
    // 규칙: 요청 카테고리에 속하고, 종료일(없으면 시작일)이 cutoff 이후면 포함. 날짜 미정은 항상 포함.
    // 정렬은 가까운 날짜순, 날짜 미정은 맨 뒤.

    @Test
    void 예정_조회시_시작일은_지났지만_종료일이_남은_연장_공연은_포함된다() {
        LocalDate today = LocalDate.now();
        persistConcert("연장 공연", today.minusDays(2), today.plusDays(1));
        entityManager.flush();

        List<Concert> result = concertRepository.findUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("연장 공연");
    }

    @Test
    void 예정_조회시_이미_종료일이_지난_공연은_제외된다() {
        LocalDate today = LocalDate.now();
        persistConcert("종료된 공연", today.minusDays(5), today.minusDays(1));
        entityManager.flush();

        List<Concert> result = concertRepository.findUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).isEmpty();
    }

    @Test
    void 예정_조회시_종료일이_없으면_시작일을_기준으로_판단한다() {
        LocalDate today = LocalDate.now();
        persistConcert("종료일_없음_미래", today.plusDays(1), null);
        persistConcert("종료일_없음_과거", today.minusDays(1), null);
        entityManager.flush();

        List<Concert> result = concertRepository.findUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("종료일_없음_미래");
    }

    @Test
    void 예정_조회시_시작일_종료일_모두_없으면_날짜_미정으로_항상_포함된다() {
        LocalDate today = LocalDate.now();
        persistConcert("날짜_미정", null, null);
        entityManager.flush();

        List<Concert> result = concertRepository.findUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("날짜_미정");
    }

    @Test
    void 예정_조회시_요청한_카테고리에_속하지_않는_공연은_제외된다() {
        LocalDate today = LocalDate.now();
        persistConcert("J팝 내한", today.plusDays(1), today.plusDays(1), ConcertCategory.STAGE);
        persistConcert("일본 페스티벌", today.plusDays(1), today.plusDays(1), ConcertCategory.FESTIVAL);
        entityManager.flush();

        List<Concert> result = concertRepository.findUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("J팝 내한");
    }

    @Test
    void 예정_조회시_카테고리_여러개를_한번에_조회할_수_있다() {
        LocalDate today = LocalDate.now();
        persistConcert("J팝 내한", today.plusDays(1), today.plusDays(1), ConcertCategory.STAGE);
        persistConcert("일본 페스티벌", today.plusDays(2), today.plusDays(2), ConcertCategory.FESTIVAL);
        entityManager.flush();

        List<Concert> result = concertRepository.findUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE, ConcertCategory.FESTIVAL), today);

        assertThat(result).extracting(Concert::getTitle)
                .containsExactlyInAnyOrder("J팝 내한", "일본 페스티벌");
    }

    @Test
    void 예정_조회_결과는_가까운_시작일_순이고_날짜_미정은_맨_뒤로_간다() {
        LocalDate today = LocalDate.now();
        persistConcert("날짜_미정", null, null);
        persistConcert("먼_공연", today.plusDays(10), today.plusDays(10));
        persistConcert("가까운_공연", today.plusDays(1), today.plusDays(1));
        entityManager.flush();

        List<Concert> result = concertRepository.findUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle)
                .containsExactly("가까운_공연", "먼_공연", "날짜_미정");
    }

    // ===== findPublishedUpcomingOrUndatedByCategories (지난 공연 상세의 다가오는 공연 미리보기) =====
    // 규칙: 예정 목록과 같은 조건·순서에서 공개 공연만, 요청한 개수까지.

    private Concert persistPublishedConcert(String title, LocalDate startDate, ConcertCategory category) {
        Concert concert = persistConcert(title, startDate, startDate, category);
        concert.changePublished(true, LocalDateTime.now());
        return concert;
    }

    @Test
    void 다가오는_공연_미리보기는_비공개_공연을_제외한다() {
        LocalDate today = LocalDate.now();
        persistPublishedConcert("공개", today.plusDays(2), ConcertCategory.STAGE);
        persistConcert("오픈_예정", today.plusDays(1), today.plusDays(1), ConcertCategory.STAGE);
        entityManager.flush();

        List<Concert> result = concertRepository.findPublishedUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today, PageRequest.of(0, 4));

        assertThat(result).extracting(Concert::getTitle).containsExactly("공개");
    }

    @Test
    void 다가오는_공연_미리보기는_요청한_카테고리의_예정_공연만_포함한다() {
        LocalDate today = LocalDate.now();
        persistPublishedConcert("내한", today.plusDays(2), ConcertCategory.STAGE);
        persistPublishedConcert("페스티벌", today.plusDays(1), ConcertCategory.FESTIVAL);
        persistPublishedConcert("지난_내한", today.minusDays(1), ConcertCategory.STAGE);
        entityManager.flush();

        List<Concert> result = concertRepository.findPublishedUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today, PageRequest.of(0, 4));

        assertThat(result).extracting(Concert::getTitle).containsExactly("내한");
    }

    @Test
    void 다가오는_공연_미리보기는_가까운_순으로_요청한_개수까지만_날짜_미정은_뒤로_간다() {
        LocalDate today = LocalDate.now();
        persistPublishedConcert("날짜_미정", null, ConcertCategory.STAGE);
        persistPublishedConcert("D+5", today.plusDays(5), ConcertCategory.STAGE);
        persistPublishedConcert("D+1", today.plusDays(1), ConcertCategory.STAGE);
        persistPublishedConcert("D+3", today.plusDays(3), ConcertCategory.STAGE);
        entityManager.flush();

        assertThat(concertRepository.findPublishedUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today, PageRequest.of(0, 4)))
                .extracting(Concert::getTitle).containsExactly("D+1", "D+3", "D+5", "날짜_미정");
        assertThat(concertRepository.findPublishedUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today, PageRequest.of(0, 2)))
                .extracting(Concert::getTitle).containsExactly("D+1", "D+3");
    }

    @Test
    @DisplayName("예정 조회에 개수를 주면 정렬 순서대로 앞에서 그 개수만 가져온다")
    void findUpcomingOrUndatedByCategories_WithPageable_ReturnsFirstNInOrder() {
        LocalDate today = LocalDate.now();
        persistConcert("날짜 미정", null, null);
        persistConcert("3일 뒤", today.plusDays(3), null);
        persistConcert("1일 뒤", today.plusDays(1), null);
        persistConcert("2일 뒤", today.plusDays(2), null);
        entityManager.flush();

        List<Concert> result = concertRepository.findUpcomingOrUndatedByCategories(
                List.of(ConcertCategory.STAGE), today, PageRequest.of(0, 2));

        assertThat(result).extracting(Concert::getTitle).containsExactly("1일 뒤", "2일 뒤");
    }

    @Test
    @DisplayName("지난 조회에 개수를 주면 최근 종료순으로 앞에서 그 개수만 가져온다")
    void findPastByCategories_WithPageable_ReturnsFirstNInOrder() {
        LocalDate today = LocalDate.now();
        persistConcert("3일 전", today.minusDays(3), null);
        persistConcert("1일 전", today.minusDays(1), null);
        persistConcert("2일 전", today.minusDays(2), null);
        entityManager.flush();

        List<Concert> result = concertRepository.findPastByCategories(
                List.of(ConcertCategory.STAGE), today, PageRequest.of(0, 2));

        assertThat(result).extracting(Concert::getTitle).containsExactly("1일 전", "2일 전");
    }

    // ===== findPastByCategories (section 지난 공연 조회) =====
    // 규칙: 요청 카테고리에 속하고, 종료일(없으면 시작일)이 cutoff 이전이면 포함. 날짜 미정은 절대 포함되지 않는다.
    // 정렬은 최근 종료순(내림차순).

    @Test
    void 지난_조회시_이미_종료된_공연만_포함된다() {
        LocalDate today = LocalDate.now();
        persistConcert("종료된 공연", today.minusDays(5), today.minusDays(1));
        entityManager.flush();

        List<Concert> result = concertRepository.findPastByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("종료된 공연");
    }

    @Test
    void 지난_조회시_아직_끝나지_않은_공연은_제외된다() {
        LocalDate today = LocalDate.now();
        persistConcert("연장 공연", today.minusDays(2), today.plusDays(1));
        entityManager.flush();

        List<Concert> result = concertRepository.findPastByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).isEmpty();
    }

    @Test
    void 지난_조회시_종료일이_없으면_시작일을_기준으로_판단한다() {
        LocalDate today = LocalDate.now();
        persistConcert("종료일_없음_과거", today.minusDays(1), null);
        persistConcert("종료일_없음_미래", today.plusDays(1), null);
        entityManager.flush();

        List<Concert> result = concertRepository.findPastByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("종료일_없음_과거");
    }

    @Test
    void 지난_조회시_날짜_미정_공연은_절대_포함되지_않는다() {
        LocalDate today = LocalDate.now();
        persistConcert("날짜_미정", null, null);
        entityManager.flush();

        List<Concert> result = concertRepository.findPastByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).isEmpty();
    }

    @Test
    void 지난_조회시_요청한_카테고리에_속하지_않는_공연은_제외된다() {
        LocalDate today = LocalDate.now();
        persistConcert("J팝 내한", today.minusDays(1), today.minusDays(1), ConcertCategory.STAGE);
        persistConcert("일본 페스티벌", today.minusDays(1), today.minusDays(1), ConcertCategory.FESTIVAL);
        entityManager.flush();

        List<Concert> result = concertRepository.findPastByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("J팝 내한");
    }

    @Test
    void 지난_조회_결과는_최근_종료일_순으로_정렬된다() {
        LocalDate today = LocalDate.now();
        persistConcert("오래전_종료", today.minusDays(10), today.minusDays(10));
        persistConcert("최근_종료", today.minusDays(1), today.minusDays(1));
        entityManager.flush();

        List<Concert> result = concertRepository.findPastByCategories(
                List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle)
                .containsExactly("최근_종료", "오래전_종료");
    }

    // ===== searchUpcomingOrUndatedByTitleAndCategories / searchPastByTitleAndCategories (검색) =====
    // 규칙: 콘서트 제목, 공연명 별칭 또는 아티스트명(원어명/기본명/한글명/별칭)으로 매칭, 요청한 카테고리에 속해야 함.
    // 날짜 포함/정렬 규칙은 findUpcomingOrUndatedByCategories/findPastByCategories와 동일.

    @Test
    void 검색_예정_조회시_콘서트_제목으로_매칭된다() {
        LocalDate today = LocalDate.now();
        persistConcert("아이유 콘서트", today.plusDays(1), today.plusDays(1));
        persistConcert("다른 공연", today.plusDays(1), today.plusDays(1));
        entityManager.flush();

        List<Concert> result = concertRepository.searchUpcomingOrUndatedByTitleAndCategories(
                "아이유", List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("아이유 콘서트");
    }

    @Test
    void 검색_예정_조회시_아티스트_원어명_한글명_별칭으로도_매칭된다() {
        LocalDate today = LocalDate.now();
        Artist artist = persistArtist("King Gnu", "King Gnu", "킹누", "킹구누");
        persistConcert("무제 공연", today.plusDays(1), today.plusDays(1), ConcertCategory.STAGE, artist);
        entityManager.flush();

        List<Concert> result = concertRepository.searchUpcomingOrUndatedByTitleAndCategories(
                "킹누", List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("무제 공연");
    }

    @Test
    void 검색_예정_조회시_요청한_카테고리에_속하지_않는_공연은_제외된다() {
        LocalDate today = LocalDate.now();
        persistConcert("페스티벌 공연", today.plusDays(1), today.plusDays(1), ConcertCategory.FESTIVAL);
        entityManager.flush();

        List<Concert> result = concertRepository.searchUpcomingOrUndatedByTitleAndCategories(
                "공연", List.of(ConcertCategory.STAGE), today);

        assertThat(result).isEmpty();
    }

    @Test
    void 검색_예정_조회_결과는_가까운_시작일_순이고_날짜_미정은_맨_뒤로_간다() {
        LocalDate today = LocalDate.now();
        persistConcert("날짜_미정_공연", null, null);
        persistConcert("먼_공연", today.plusDays(10), today.plusDays(10));
        persistConcert("가까운_공연", today.plusDays(1), today.plusDays(1));
        entityManager.flush();

        List<Concert> result = concertRepository.searchUpcomingOrUndatedByTitleAndCategories(
                "공연", List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle)
                .containsExactly("가까운_공연", "먼_공연", "날짜_미정_공연");
    }

    @Test
    void 검색_지난_조회시_아티스트명으로도_매칭되고_최근_종료일_순으로_정렬된다() {
        LocalDate today = LocalDate.now();
        Artist artist = persistArtist("King Gnu", "King Gnu", "킹누", null);
        persistConcert("오래전_종료", today.minusDays(10), today.minusDays(10), ConcertCategory.STAGE, artist);
        persistConcert("최근_종료", today.minusDays(1), today.minusDays(1), ConcertCategory.STAGE, artist);
        entityManager.flush();

        List<Concert> result = concertRepository.searchPastByTitleAndCategories(
                "킹누", List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle)
                .containsExactly("최근_종료", "오래전_종료");
    }

    @Test
    void 검색_지난_조회시_날짜_미정_공연은_포함되지_않는다() {
        LocalDate today = LocalDate.now();
        persistConcert("날짜_미정_공연", null, null);
        entityManager.flush();

        List<Concert> result = concertRepository.searchPastByTitleAndCategories(
                "공연", List.of(ConcertCategory.STAGE), today);

        assertThat(result).isEmpty();
    }

    @Test
    void 검색_지난_조회시_요청한_카테고리에_속하지_않는_공연은_제외된다() {
        LocalDate today = LocalDate.now();
        persistConcert("페스티벌 공연", today.minusDays(1), today.minusDays(1), ConcertCategory.FESTIVAL);
        entityManager.flush();

        List<Concert> result = concertRepository.searchPastByTitleAndCategories(
                "공연", List.of(ConcertCategory.STAGE), today);

        assertThat(result).isEmpty();
    }

    // ===== 검색: 공연명 별칭 =====
    // 규칙: 관리자가 입력한 공연명 별칭으로도 찾는다(대소문자 무시, 부분 일치). 별칭이 여러 개 걸려도 같은 공연은 한 번만 나온다.

    private Concert persistConcertWithAliases(String title, LocalDate date, List<String> aliases) {
        Concert concert = persistConcert(title, date, date, ConcertCategory.STAGE);
        concert.replaceTitleAliases(aliases);
        return concert;
    }

    @Test
    void 검색_예정_조회시_공연명_별칭으로_매칭된다() {
        LocalDate today = LocalDate.now();
        persistConcertWithAliases("Official HIGE DANdism Arena Tour", today.plusDays(1), List.of("히게단"));
        persistConcertWithAliases("다른 공연", today.plusDays(1), List.of("다른 별칭"));
        entityManager.flush();
        entityManager.clear();

        List<Concert> result = concertRepository.searchUpcomingOrUndatedByTitleAndCategories(
                "히게단", List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("Official HIGE DANdism Arena Tour");
    }

    @Test
    void 검색_지난_조회시_공연명_별칭으로_매칭된다() {
        LocalDate today = LocalDate.now();
        persistConcertWithAliases("Official HIGE DANdism Arena Tour", today.minusDays(1), List.of("히게단"));
        entityManager.flush();
        entityManager.clear();

        List<Concert> result = concertRepository.searchPastByTitleAndCategories(
                "히게단", List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("Official HIGE DANdism Arena Tour");
    }

    @Test
    void 검색_공연명_별칭은_대소문자_구분_없이_부분_일치로_매칭된다() {
        LocalDate today = LocalDate.now();
        persistConcertWithAliases("YOASOBI ASIA TOUR", today.plusDays(1), List.of("Yoasobi Seoul Live"));
        entityManager.flush();
        entityManager.clear();

        List<Concert> result = concertRepository.searchUpcomingOrUndatedByTitleAndCategories(
                "seoul", List.of(ConcertCategory.STAGE), today);

        assertThat(result).extracting(Concert::getTitle).containsExactly("YOASOBI ASIA TOUR");
    }

    @Test
    void 검색_공연명_별칭이_여러_개_걸려도_같은_공연은_한_번만_나온다() {
        LocalDate today = LocalDate.now();
        persistConcertWithAliases("Official HIGE DANdism", today.plusDays(1), List.of("히게단", "오피셜히게단디즘"));
        entityManager.flush();
        entityManager.clear();

        List<Concert> result = concertRepository.searchUpcomingOrUndatedByTitleAndCategories(
                "히게단", List.of(ConcertCategory.STAGE), today);

        assertThat(result).hasSize(1);
    }
}