package com.loop.loop_backend.Concert.service;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.Artist.service.ArtistService;
import com.loop.loop_backend.Artist.service.ArtistServiceImpl;
import com.loop.loop_backend.Chat.domain.ChatRoom;
import com.loop.loop_backend.Chat.domain.ChatRoomType;
import com.loop.loop_backend.Chat.repository.ChatRoomRepository;
import com.loop.loop_backend.CompanionHeart.domain.CompanionHeart;
import com.loop.loop_backend.CompanionHeart.repository.CompanionHeartRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertScheduleRequest;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertUpdateRequest;
import com.loop.loop_backend.Concert.repository.AdminConcertRepository;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Concert.repository.ticket.ConcertGeneralSaleRepository;
import com.loop.loop_backend.Concert.repository.ticket.ConcertPresaleRepository;
import com.loop.loop_backend.ConcertImport.domain.ConcertImport;
import com.loop.loop_backend.ConcertImport.domain.ImportStatus;
import com.loop.loop_backend.ConcertImport.repository.ConcertImportRepository;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.Performance.service.PerformanceSync;
import com.loop.loop_backend.Setlist.domain.Setlist;
import com.loop.loop_backend.Setlist.domain.SetlistType;
import com.loop.loop_backend.Setlist.domain.SetlistVote;
import com.loop.loop_backend.Setlist.repository.SetlistRepository;
import com.loop.loop_backend.Setlist.repository.SetlistVoteRepository;
import com.loop.loop_backend.Setlist.service.SetlistDataGuard;
import com.loop.loop_backend.Song.Repository.SongRepository;
import com.loop.loop_backend.Song.domain.Song;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.Venue.repository.VenueRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ConstraintViolations;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.infra.itunes.ItunesClient;
import com.loop.loop_backend.support.ConcertFixtures;
import com.loop.loop_backend.support.MySqlJpaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 공연 일정 참조 보호를 실제 MySQL 8.0(InnoDB)에서 확인한다(요청서 4-5, 4-7, STEP 3).
 * - 참조 중인 개별 일정은 DB FK(RESTRICT)가 삭제를 막는다 - 서비스 사전 검사를 건너뛰어도 마지막에 막히고, 같은 409로 바뀐다.
 * - 409가 나면 한 요청의 일정 추가·삭제·시각 변경·다른 필드 변경이 모두 롤백되고 시작일·종료일도 그대로다.
 * - 공연 전체 삭제(어드민 공연 삭제, 아티스트 삭제)는 참조 데이터를 먼저 지워 FK에 걸리지 않는다. 채팅방·수집 공연도 같이 정리된다.
 * - 동행글 중복 작성(유니크 위반)과 지워진 일정 참조(FK 위반)를 제약 이름으로 구분할 수 있다.
 *
 * 서비스는 스프링 빈으로 띄워 @Transactional이 실제로 커밋·롤백되게 하고, 테스트 자체는 트랜잭션 없이 돈다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({AdminConcertService.class, ConcertDeletionService.class, ConcertScheduleGuard.class, PerformanceSync.class,
        SetlistDataGuard.class, ArtistServiceImpl.class})
class ConcertScheduleReferenceMySqlTest extends MySqlJpaTestSupport {

    private static final LocalDate DEC_5 = LocalDate.of(2026, 12, 5);
    private static final LocalDate DEC_6 = LocalDate.of(2026, 12, 6);
    private static final LocalDate DEC_7 = LocalDate.of(2026, 12, 7);

    @Autowired private AdminConcertService adminConcertService;
    @Autowired private ConcertDeletionService concertDeletionService;
    @Autowired private ArtistService artistService;
    @MockitoBean private ItunesClient itunesClient;

    @Autowired private ConcertRepository concertRepository;
    @Autowired private AdminConcertRepository adminConcertRepository;
    @Autowired private ArtistRepository artistRepository;
    @Autowired private VenueRepository venueRepository;
    @Autowired private ConcertPresaleRepository presaleRepository;
    @Autowired private ConcertGeneralSaleRepository generalSaleRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private PerformanceSync performanceSync;
    @Autowired private CompanionPostRepository companionPostRepository;
    @Autowired private CompanionHeartRepository companionHeartRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ConcertImportRepository concertImportRepository;
    @Autowired private SetlistRepository setlistRepository;
    @Autowired private SetlistVoteRepository setlistVoteRepository;
    @Autowired private SongRepository songRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private DataSource dataSource;
    @Autowired private PlatformTransactionManager transactionManager;

    private JdbcTemplate jdbc;
    private int userSeq;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(dataSource);
    }

    /** 모든 테이블을 비운다. FK가 걸린 테이블이 많아 한 연결에서 FK 검사를 끄고 TRUNCATE 한다. */
    @AfterEach
    void cleanUp() {
        jdbc.execute((ConnectionCallback<Void>) con -> {
            try (Statement st = con.createStatement()) {
                List<String> tables = new ArrayList<>();
                try (ResultSet rs = st.executeQuery(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()")) {
                    while (rs.next()) tables.add(rs.getString(1));
                }
                st.execute("SET FOREIGN_KEY_CHECKS = 0");
                for (String table : tables) st.execute("TRUNCATE TABLE `" + table + "`");
                st.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
            return null;
        });
    }

    // ---------- 데이터 만들기 ----------

    private User user() {
        String name = "u" + (++userSeq);
        User user = User.builder().authProvider(AuthProvider.KAKAO).providerId(name)
                .status(Status.ACTIVE).onboardingCompleted(true).build();
        user.completeOnboarding(name, LocalDate.of(2000, 1, 1), Gender.FEMALE);
        return userRepository.save(user);
    }

    private Artist artist(String name) {
        return artistRepository.save(Artist.builder().name(name).build());
    }

    /** 일정이 있는 공연을 저장한다(저장 전에 일정을 넣어 일정 id가 함께 생긴다). */
    private Concert concert(ConcertCategory category, Artist artist, ConcertSchedule.Slot... slots) {
        Concert concert = Concert.builder().title("공연").category(category).artist(artist).build();
        concert.replaceSchedules(List.of(slots));
        return concertRepository.save(concert);
    }

    private static ConcertSchedule.Slot slot(LocalDate date, LocalTime time) {
        return new ConcertSchedule.Slot(date, time);
    }

    private CompanionPost companion(Concert concert, int day) {
        return companionPostRepository.save(CompanionPost.builder().user(user()).concert(concert)
                .schedule(ConcertFixtures.day(concert, day)).activities(Set.of(CompanionActivity.MEAL)).build());
    }

    private Performance lineup(Concert festival, Artist artist, int... days) {
        Performance p = Performance.builder().concert(festival).artist(artist)
                .schedule(ConcertFixtures.day(festival, days[0])).displayOrder(1).build();
        for (int i = 1; i < days.length; i++) p.addSchedule(ConcertFixtures.day(festival, days[i]));
        return performanceRepository.save(p);
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private static AdminConcertUpdateRequest.AdminConcertUpdateRequestBuilder patch() {
        return AdminConcertUpdateRequest.builder();
    }

    private static List<AdminConcertScheduleRequest> on(Object... dateTimePairs) {
        List<AdminConcertScheduleRequest> list = new ArrayList<>();
        for (int i = 0; i < dateTimePairs.length; i += 2) {
            list.add(new AdminConcertScheduleRequest((LocalDate) dateTimePairs[i], (LocalTime) dateTimePairs[i + 1]));
        }
        return list;
    }

    private static void assertErrorCode(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(expected);
    }

    // ---------- 개별 일정 삭제: DB FK ----------

    @Test
    void 동행글이_관람일로_고른_일정은_DB가_삭제를_막는다() {
        Concert concert = concert(ConcertCategory.STAGE, null, slot(DEC_5, null));
        companion(concert, 1);
        Long scheduleId = ConcertFixtures.day(concert, 1).getId();

        assertThatThrownBy(() -> jdbc.update("DELETE FROM concert_schedules WHERE id = ?", scheduleId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(CompanionPost.FK_SCHEDULE);
        assertThat(count("SELECT COUNT(*) FROM concert_schedules")).isEqualTo(1);
    }

    @Test
    void 라인업이_출연하는_일정은_DB가_삭제를_막는다() {
        Concert festival = concert(ConcertCategory.FESTIVAL, null, slot(DEC_5, null));
        lineup(festival, artist("Yuuri"), 1);
        Long scheduleId = ConcertFixtures.day(festival, 1).getId();

        assertThatThrownBy(() -> jdbc.update("DELETE FROM concert_schedules WHERE id = ?", scheduleId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(Performance.FK_SCHEDULE);
    }

    // ---------- 일정 수정 409 + 롤백 ----------

    @Test
    void 여러_일정_변경이_담긴_수정이_409면_일정_시각_시작일_종료일_다른_필드가_모두_그대로다() {
        Concert concert = concert(ConcertCategory.STAGE, null, slot(DEC_5, LocalTime.of(18, 0)), slot(DEC_6, null));
        companion(concert, 2); // 12/6에 동행글

        // 제목 변경 + 12/5 시각 변경 + 12/7 추가 + 12/6 삭제(동행글 있음)
        assertErrorCode(() -> adminConcertService.update(concert.getId(), patch()
                        .title("바뀐 제목")
                        .schedules(on(DEC_5, LocalTime.of(19, 0), DEC_7, null)).build()),
                ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);

        assertThat(jdbc.queryForList("SELECT show_date, start_time FROM concert_schedules ORDER BY show_date"))
                .extracting(r -> r.get("show_date").toString(), r -> String.valueOf(r.get("start_time")))
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("2026-12-05", "18:00:00"),
                        org.assertj.core.groups.Tuple.tuple("2026-12-06", "null"));
        Map<String, Object> row = jdbc.queryForMap("SELECT title, start_date, end_date FROM concerts WHERE id = ?", concert.getId());
        assertThat(row.get("title")).isEqualTo("공연");
        assertThat(row.get("start_date").toString()).isEqualTo("2026-12-05");
        assertThat(row.get("end_date").toString()).isEqualTo("2026-12-06");
    }

    /** 사전 검사를 건너뛰는 보호: 검사와 삭제 사이에 동시 요청이 참조를 만든 상황을 흉내 낸다. */
    private AdminConcertService serviceWithoutPreCheck() {
        ConcertScheduleGuard noPreCheck = new ConcertScheduleGuard(companionPostRepository, performanceRepository) {
            @Override
            public void requireUnreferenced(Collection<Long> scheduleIds) {
                // 동시 등록으로 사전 검사 시점에는 참조가 없었던 것처럼
            }
        };
        return new AdminConcertService(concertRepository, adminConcertRepository, artistRepository, venueRepository,
                presaleRepository, generalSaleRepository, performanceRepository, performanceSync, noPreCheck);
    }

    @Test
    void 사전_검사를_지나도_DB_FK가_참조_일정_삭제를_막고_같은_409로_바뀌며_모두_롤백된다() {
        Concert concert = concert(ConcertCategory.STAGE, null, slot(DEC_5, null), slot(DEC_6, null));
        companion(concert, 2);
        Concert festival = concert(ConcertCategory.FESTIVAL, null, slot(DEC_5, null), slot(DEC_6, null));
        lineup(festival, artist("Yuuri"), 2);
        AdminConcertService service = serviceWithoutPreCheck();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertErrorCode(() -> tx.executeWithoutResult(s -> service.update(concert.getId(), patch()
                .title("바뀐 제목").schedules(on(DEC_5, null)).build())), ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
        assertErrorCode(() -> tx.executeWithoutResult(s -> service.update(festival.getId(), patch()
                .schedules(on(DEC_5, null)).build())), ErrorCode.CONCERT_SCHEDULE_HAS_LINEUP);

        assertThat(count("SELECT COUNT(*) FROM concert_schedules")).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT title FROM concerts WHERE id = ?", String.class, concert.getId()))
                .isEqualTo("공연");
    }

    // ---------- 공연 전체 삭제 ----------

    @Test
    void 일정을_참조하는_데이터가_있으면_공연을_바로_지우는_예전_방식은_실패한다() {
        Concert concert = concert(ConcertCategory.STAGE, null, slot(DEC_5, null));
        companion(concert, 1);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        // JPA cascade가 일정을 먼저 DELETE하는데 동행글은 아직 남아 있다(공연이 지워질 때 DB CASCADE로 지워질 예정) → FK
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            concertRepository.deleteById(concert.getId());
            concertRepository.flush();
        })).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(CompanionPost.FK_SCHEDULE);
    }

    @Test
    void 공통_공연_삭제는_동행글_하트_라인업_셋리스트_투표를_함께_지우고_채팅방과_수집_공연을_정리한다() {
        // given - 페스티벌 하나에 일정을 참조하는 모든 데이터
        Concert festival = concert(ConcertCategory.FESTIVAL, null, slot(DEC_5, null), slot(DEC_6, null));
        Artist yuuri = artist("Yuuri");
        CompanionPost post = companion(festival, 1);
        companionHeartRepository.save(CompanionHeart.builder().user(user()).companionPost(post).build());
        ChatRoom room = chatRoomRepository.save(ChatRoom.builder().type(ChatRoomType.DIRECT)
                .post(post).concertId(festival.getId()).build());
        Performance headliner = lineup(festival, yuuri, 1, 2);
        headliner.changeHeadliner(true);
        performanceRepository.save(headliner);
        Song song = songRepository.save(Song.builder().artist(yuuri).titleOriginal("ドライフラワー").sortOrder(1).build());
        setlistRepository.save(Setlist.builder().performance(headliner).type(SetlistType.ACTUAL).songs(List.of(song)).build());
        setlistVoteRepository.save(SetlistVote.builder().performance(headliner).user(user()).songs(Set.of(song)).build());
        ConcertImport imported = ConcertImport.builder().kopisId("PF1").title("공연")
                .suggestedCategory(ConcertCategory.FESTIVAL).build();
        imported.markApproved(festival.getId());
        concertImportRepository.save(imported);

        // when
        concertDeletionService.delete(festival.getId());

        // then
        for (String table : List.of("concerts", "concert_schedules", "companion_posts", "companion_hearts",
                "performances", "performance_schedules", "setlists", "setlist_votes")) {
            assertThat(count("SELECT COUNT(*) FROM " + table)).as(table).isZero();
        }
        Map<String, Object> chat = jdbc.queryForMap("SELECT post_id, concert_id FROM chat_rooms WHERE id = ?", room.getId());
        assertThat(chat.get("post_id")).isNull();      // 대화는 남기고 글 연결만 끊는다
        assertThat(chat.get("concert_id")).isNull();   // 지워진 공연 id가 남지 않는다
        ConcertImport reloaded = concertImportRepository.findById(imported.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(ImportStatus.DELETED);
        assertThat(reloaded.getPublishedConcertId()).isNull();
        assertThat(count("SELECT COUNT(*) FROM song")).isEqualTo(1); // 곡은 아티스트의 것이라 남는다
    }

    @Test
    void 아티스트를_지우면_그_아티스트의_공연은_같은_규칙으로_지워지고_라인업으로만_나온_페스티벌은_남는다() {
        // given - Yuuri 내한 공연(동행글·채팅방 있음) + Yuuri·Vaundy가 나오는 다른 페스티벌
        Artist yuuri = artist("Yuuri");
        Artist vaundy = artist("Vaundy");
        Concert solo = concert(ConcertCategory.STAGE, yuuri, slot(DEC_5, null));
        performanceRepository.save(Performance.solo(solo, yuuri));
        CompanionPost post = companion(solo, 1);
        ChatRoom room = chatRoomRepository.save(ChatRoom.builder().type(ChatRoomType.DIRECT)
                .post(post).concertId(solo.getId()).build());
        Concert festival = concert(ConcertCategory.FESTIVAL, null, slot(DEC_6, null), slot(DEC_7, null));
        lineup(festival, yuuri, 1, 2);
        Performance vaundyLineup = lineup(festival, vaundy, 2);
        companion(festival, 2);

        // when
        artistService.deleteArtist(yuuri.getId());

        // then - 내한 공연은 지워지고 채팅방은 공연 id가 정리된다
        assertThat(concertRepository.existsById(solo.getId())).isFalse();
        assertThat(count("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = ?", solo.getId())).isZero();
        assertThat(jdbc.queryForMap("SELECT post_id, concert_id FROM chat_rooms WHERE id = ?", room.getId()))
                .containsEntry("post_id", null).containsEntry("concert_id", null);
        // 페스티벌은 일정·동행글·다른 라인업과 함께 남고, Yuuri 출연 정보와 그 출연 일정 연결만 빠진다
        assertThat(concertRepository.existsById(festival.getId())).isTrue();
        assertThat(count("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = ?", festival.getId())).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM companion_posts WHERE concert_id = ?", festival.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM performances WHERE concert_id = ?", festival.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM performance_schedules WHERE performance_id = ?", vaundyLineup.getId()))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM performance_schedules")).isEqualTo(1);
        assertThat(artistRepository.existsById(yuuri.getId())).isFalse();
    }

    // ---------- 유니크 위반 vs FK 위반 ----------

    @Test
    void 같은_관람일_중복_작성은_유니크_위반이고_지워진_일정을_가리키면_FK_위반으로_구분된다() {
        Concert concert = concert(ConcertCategory.STAGE, null, slot(DEC_5, null), slot(DEC_6, null));
        User me = user();
        companionPostRepository.save(CompanionPost.builder().user(me).concert(concert)
                .schedule(ConcertFixtures.day(concert, 1)).activities(Set.of(CompanionActivity.MEAL)).build());

        // 같은 사람, 같은 관람일
        DataIntegrityViolationException duplicate = catchViolation(() -> companionPostRepository.saveAndFlush(
                CompanionPost.builder().user(me).concert(concert).schedule(ConcertFixtures.day(concert, 1))
                        .activities(Set.of(CompanionActivity.MEAL)).build()));
        assertThat(ConstraintViolations.violated(duplicate, CompanionPost.UQ_USER_SCHEDULE)).isTrue();
        assertThat(ConstraintViolations.violated(duplicate, CompanionPost.FK_SCHEDULE)).isFalse();

        // 그사이 지워진 일정(12/6)을 가리키는 글
        ConcertSchedule dec6 = ConcertFixtures.day(concert, 2);
        jdbc.update("DELETE FROM concert_schedules WHERE id = ?", dec6.getId());
        DataIntegrityViolationException gone = catchViolation(() -> companionPostRepository.saveAndFlush(
                CompanionPost.builder().user(me).concert(concert).schedule(dec6)
                        .activities(Set.of(CompanionActivity.MEAL)).build()));
        assertThat(ConstraintViolations.violated(gone, CompanionPost.FK_SCHEDULE)).isTrue();
        assertThat(ConstraintViolations.violated(gone, CompanionPost.UQ_USER_SCHEDULE)).isFalse();
    }

    private static DataIntegrityViolationException catchViolation(Runnable action) {
        try {
            action.run();
        } catch (DataIntegrityViolationException e) {
            return e;
        }
        throw new AssertionError("DB 제약 위반이 나야 한다");
    }
}
