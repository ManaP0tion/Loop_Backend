package com.loop.loop_backend.Concert.repository;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.CompanionHeart.domain.CompanionHeart;
import com.loop.loop_backend.CompanionHeart.repository.CompanionHeartRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostSpecifications;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Lineup.dto.LineupItemResponse;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.support.ConcertFixtures;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

// 공연 일정·DAY 번호를 쓰는 목록 요구사항(STEP 4 N+1 점검):
// - 관람 DAY("DAY2")는 공연 일정 목록으로, 관람 날짜는 고른 일정으로 계산한다. 목록이 여러 공연에 걸쳐도
//   공연마다·글마다 일정을 따로 조회하지 않는다 - 항목 수와 상관없이 쿼리 수가 같다.
// - 라인업의 출연 DAY 번호도 출연자마다 일정을 따로 조회하지 않는다.
// 목록 조회 + 화면에 나가는 값 계산(getWatchDay·getWatchDate·dayNumbers)까지 쿼리 수에 포함해서 본다.
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class ScheduleListQueryCountTest {

    private static final LocalDate DAY_1 = LocalDate.now().plusMonths(1);

    @Autowired private CompanionPostRepository companionPostRepository;
    @Autowired private CompanionHeartRepository companionHeartRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private EntityManager em;

    private int seq;
    private User me;

    @BeforeEach
    void setUp() {
        me = user();
    }

    private User user() {
        String name = "u" + (++seq);
        User user = User.builder().authProvider(AuthProvider.KAKAO).providerId(name).status(Status.ACTIVE)
                .onboardingCompleted(true).build();
        user.completeOnboarding(name, LocalDate.of(2000, 1, 1), Gender.FEMALE);
        em.persist(user);
        return user;
    }

    /** 사흘짜리 공연 */
    private Concert concert(ConcertCategory category) {
        Concert concert = ConcertFixtures.scheduledDays(Concert.builder().title("공연" + (++seq)).category(category)
                .published(true).build(), DAY_1, 3);
        em.persist(concert);
        return concert;
    }

    private CompanionPost post(User author, Concert concert, int day) {
        CompanionPost post = CompanionPost.builder().user(author).concert(concert)
                .schedule(ConcertFixtures.day(concert, day)).activities(Set.of(CompanionActivity.MEAL)).build();
        em.persist(post);
        return post;
    }

    private long queryCount(Supplier<List<?>> listAndRender) {
        em.flush();
        em.clear();
        Statistics stats = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        assertThat(listAndRender.get()).isNotEmpty();
        return stats.getPrepareStatementCount();
    }

    /** 동행 카드에 나가는 관람 DAY·관람 날짜 */
    private static List<String> render(List<CompanionPost> posts) {
        return posts.stream().map(p -> p.getWatchDay() + " " + p.getWatchDate()).toList();
    }

    @Test
    void 내_동행_프로필_목록은_공연이_늘어도_쿼리_수가_같다() {
        post(me, concert(ConcertCategory.STAGE), 2);
        long one = queryCount(() -> render(companionPostRepository.findAllByUser(me)));

        for (int i = 0; i < 4; i++) post(me, concert(ConcertCategory.STAGE), 3);
        long five = queryCount(() -> render(companionPostRepository.findAllByUser(me)));

        assertThat(one).isPositive();
        assertThat(five).isEqualTo(one);
    }

    @Test
    void 하트한_프로필_목록은_공연이_늘어도_쿼리_수가_같다() {
        em.persist(CompanionHeart.builder().user(me).companionPost(post(user(), concert(ConcertCategory.STAGE), 2)).build());
        Supplier<List<?>> hearted = () -> render(companionHeartRepository.findAllByUser_IdOrderByCreatedAtDesc(me.getId())
                .stream().map(CompanionHeart::getCompanionPost).toList());
        long one = queryCount(hearted);

        for (int i = 0; i < 4; i++) {
            em.persist(CompanionHeart.builder().user(me).companionPost(post(user(), concert(ConcertCategory.STAGE), 1)).build());
        }
        long five = queryCount(hearted);

        assertThat(five).isEqualTo(one);
    }

    @Test
    void 한_공연의_동행_목록은_글이_늘어도_쿼리_수가_같다() {
        Concert festival = concert(ConcertCategory.FESTIVAL);
        post(user(), festival, 1);
        Supplier<List<?>> pool = () -> render(companionPostRepository.findAll(
                CompanionPostSpecifications.concertIdEquals(festival.getId())));
        long one = queryCount(pool);

        for (int i = 0; i < 4; i++) post(user(), festival, 1 + i % 3);
        long five = queryCount(pool);

        assertThat(five).isEqualTo(one);
    }

    @Test
    void 라인업_목록은_출연자가_늘어도_쿼리_수가_같다() {
        Concert festival = concert(ConcertCategory.FESTIVAL);
        lineup(festival, 1);
        Supplier<List<?>> list = () -> performanceRepository.findByConcertIdOrderByDisplayOrderAsc(festival.getId())
                .stream().map(LineupItemResponse::from).toList();
        long one = queryCount(list);

        for (int i = 0; i < 4; i++) lineup(festival, 1 + i % 3);
        long five = queryCount(list);

        assertThat(five).isEqualTo(one);
    }

    @Test
    void 여러_출연_정보의_출연_날짜를_읽어도_출연_정보가_늘어도_쿼리_수가_같다() {
        // 지난 셋리스트 목록처럼 출연 정보마다 출연 날짜(showDates)를 쓰는 경우
        Concert festival = concert(ConcertCategory.FESTIVAL);
        lineup(festival, 1);
        Supplier<List<?>> dates = () -> performanceRepository.findAll().stream().map(Performance::showDates).toList();
        long one = queryCount(dates);

        for (int i = 0; i < 4; i++) lineup(concert(ConcertCategory.FESTIVAL), 2);
        long five = queryCount(dates);

        assertThat(five).isEqualTo(one);
    }

    private void lineup(Concert festival, int day) {
        Artist artist = Artist.builder().name("아티스트" + (++seq)).build();
        em.persist(artist);
        em.persist(Performance.builder().concert(festival).artist(artist)
                .schedule(ConcertFixtures.day(festival, day)).displayOrder(seq).build());
    }
}
