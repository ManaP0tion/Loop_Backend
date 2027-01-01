package com.loop.loop_backend.Concert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.CompanionPost.dto.CompanionRequestDto;
import com.loop.loop_backend.CompanionPost.service.CompanionServiceImpl;
import com.loop.loop_backend.Concert.domain.CompanionStatus;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertScheduleRequest;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertUpdateRequest;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Concert.service.NewConcertNotificationService;
import com.loop.loop_backend.Lineup.dto.LineupAddRequest;
import com.loop.loop_backend.Lineup.service.LineupService;
import com.loop.loop_backend.Performance.service.PerformanceSync;
import com.loop.loop_backend.Setlist.service.SetlistDataGuard;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.Venue.domain.Venue;
import com.loop.loop_backend.Venue.repository.VenueRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.support.MySqlJpaTestSupport;
import com.loop.loop_backend.support.SqlRecorder;
import com.loop.loop_backend.Admin.controller.AdminController;
import com.loop.loop_backend.Storage.service.S3StorageService;
import org.springframework.mock.web.MockMultipartFile;
import java.lang.reflect.Constructor;
import java.time.LocalDateTime;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 공연 일정 동시성(STEP 8) - MySQL 8.0(InnoDB)에서 실제 두 트랜잭션으로 확인한다.
 *
 * 순서를 정해서 재현한다: 트랜잭션 A가 실제 서비스 메서드를 실행하고 커밋하지 않은 채 기다리는 동안, 트랜잭션 B를 다른 스레드에서
 * 실행해 InnoDB가 B를 락 대기(LOCK WAIT)에 넣는 것을 확인한 뒤 A를 커밋(또는 롤백)한다. 둘 다 사전 검사는 통과한 상태다.
 *   1·2. 일정 삭제 vs 동행글 작성: 어느 쪽이 먼저든 잘못된 참조가 남지 않고, 나중 쪽이 정해진 409·400을 받는다.
 *   3·4. 일정 삭제 vs 라인업 등록: 같음.
 *   5~9. 두 관리자의 일정 목록 동시 수정: 공연 행 쓰기 락(AdminConcertService.update)으로 한 줄로 서서, 나중 수정이 앞 수정이
 *        반영된 일정을 읽는다 → 일정과 시작일·종료일이 항상 일치한다. 같은 날짜 동시 추가도 중복 없이 성공, 다른 공연은 기다리지 않는다,
 *        실패·롤백하면 락이 풀린다.
 *   10~13. 락을 쓰지 않는 다른 공연 쓰기(포스터 업로드·새 공연 알림 표시)와 겹칠 때: Concert의 @DynamicUpdate로 UPDATE가
 *        바뀐 컬럼만 써서 양쪽 변경이 모두 남는다(실제 SQL을 SqlRecorder로 확인).
 *
 * (STEP 3의 '사전 검사를 건너뛴 FK 검증'(ConcertScheduleReferenceMySqlTest)은 FK가 마지막 방어선인지를 본 것이고,
 *  여기는 실제로 겹친 트랜잭션에서의 결과를 본다)
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.loop.loop_backend.support.SqlRecorder")
@Import({NewConcertNotificationService.class, AdminConcertService.class, PerformanceSync.class, SetlistDataGuard.class, ConcertScheduleGuard.class,
        LineupService.class, CompanionServiceImpl.class})
class ConcertScheduleConcurrencyMySqlTest extends MySqlJpaTestSupport {

    private static final LocalDate DEC_5 = LocalDate.of(2026, 12, 5);
    private static final LocalDate DEC_6 = LocalDate.of(2026, 12, 6);
    private static final LocalDate DEC_12 = LocalDate.of(2026, 12, 12);

    @Autowired private AdminConcertService adminConcertService;
    @Autowired private LineupService lineupService;
    @Autowired private CompanionServiceImpl companionService;
    @Autowired private ConcertRepository concertRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ArtistRepository artistRepository;
    @Autowired private VenueRepository venueRepository;
    @Autowired private NewConcertNotificationService newConcertNotificationService;
    @Autowired private DataSource dataSource;
    @Autowired private PlatformTransactionManager transactionManager;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private JdbcTemplate jdbc;
    /** 락 대기 확인용(information_schema.innodb_trx는 PROCESS 권한이 있어야 보인다 - 테스트 계정에는 없어 root로 본다). */
    private JdbcTemplate rootJdbc;
    private final List<Holder> holders = new ArrayList<>();

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(dataSource);
        rootJdbc = new JdbcTemplate(new DriverManagerDataSource(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword()));
    }

    @AfterEach
    void cleanUp() {
        holders.forEach(Holder::releaseQuietly);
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

    // ---------- 준비 ----------

    /**
     * 공개된 동행 모집 중 페스티벌(관리자 수정의 공개 필수값 - 포스터·공연장 - 을 채운다).
     * 단독 공연이면 관리자 수정이 출연 정보를 만들어 동시 수정에 다른 충돌이 섞이므로 페스티벌로 둔다(페스티벌도 동행을 쓴다).
     */
    private Concert concert(ConcertCategory category, LocalDate... dates) {
        Venue venue = venueRepository.save(Venue.builder().name("공연장").address("서울").build());
        Concert concert = Concert.builder().title("공연").category(category).published(true)
                .posterUrl("https://poster").linkedVenue(venue)
                .companionStatus(CompanionStatus.OPEN).build();
        concert.replaceSchedules(java.util.Arrays.stream(dates).map(d -> new ConcertSchedule.Slot(d, null)).toList());
        return concertRepository.save(concert);
    }

    private long scheduleId(Concert concert, LocalDate date) {
        return jdbc.queryForObject("SELECT id FROM concert_schedules WHERE concert_id = ? AND show_date = ?",
                Long.class, concert.getId(), date);
    }

    private User user() {
        String name = "u" + System.nanoTime() % 100000;
        User user = User.builder().authProvider(AuthProvider.KAKAO).providerId("c" + System.nanoTime()).status(Status.ACTIVE)
                .onboardingCompleted(true).build();
        user.completeOnboarding(name, LocalDate.of(2000, 1, 1), Gender.FEMALE);
        return userRepository.save(user);
    }

    private Artist artist() {
        return artistRepository.save(Artist.builder().name("아티스트" + System.nanoTime()).build());
    }

    private CompanionRequestDto companionRequest(Concert concert, long scheduleId) throws Exception {
        return objectMapper.readValue("""
                {"concertId": %d, "scheduleId": %d, "activities": ["MEAL"], "watchStyle": "NORMAL"}
                """.formatted(concert.getId(), scheduleId), CompanionRequestDto.class);
    }

    private void keepOnly(Concert concert, LocalDate... dates) {
        adminConcertService.update(concert.getId(), AdminConcertUpdateRequest.builder()
                .schedules(java.util.Arrays.stream(dates).map(d -> new AdminConcertScheduleRequest(d, null)).toList())
                .build());
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    // ---------- 두 트랜잭션 조정 ----------

    /** 트랜잭션 안에서 action을 실행하고, 커밋·롤백 신호가 올 때까지 트랜잭션을 연 채 기다린다. */
    private final class Holder {
        private final CountDownLatch done = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean commit = true;
        private final CompletableFuture<Void> future;

        Holder(Consumer<Void> action) {
            future = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                action.accept(null);
                done.countDown();
                await(release);
                if (!commit) status.setRollbackOnly();
            }));
            holders.add(this);
        }

        /** action이 끝날 때까지(= 쓰기는 했고 아직 커밋 전) 기다린다. */
        Holder started() throws Exception {
            if (!done.await(10, TimeUnit.SECONDS)) future.get(1, TimeUnit.SECONDS); // 먼저 실패했으면 그 예외를 낸다
            return this;
        }

        void commit() throws Exception {
            release.countDown();
            future.get(10, TimeUnit.SECONDS);
        }

        /** 커밋 신호만 보내고 기다리지 않는다(커밋이 락을 기다리게 될 때). */
        CompletableFuture<Void> commitLater() {
            release.countDown();
            return future;
        }

        void rollback() throws Exception {
            commit = false;
            release.countDown();
            future.get(10, TimeUnit.SECONDS);
        }

        void releaseQuietly() {
            release.countDown();
            try { future.get(10, TimeUnit.SECONDS); } catch (Exception ignored) { }
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("신호를 기다리다 시간 초과");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 다른 스레드에서 실행하고, InnoDB가 그 트랜잭션을 락 대기에 넣을 때까지 기다린다. */
    private CompletableFuture<Void> startBlocked(Runnable action) throws InterruptedException {
        return awaitLockWait(CompletableFuture.runAsync(action));
    }

    /** future의 트랜잭션이 InnoDB 락 대기에 들어갈 때까지 기다린다. */
    private CompletableFuture<Void> awaitLockWait(CompletableFuture<Void> future) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            // innodb_trx의 LOCK WAIT가 잡히지 않을 때가 있어(스냅샷 캐시), 한 문장에서 1초 넘게 멈춘 세션도 대기로 본다
            Long waiting = rootJdbc.queryForObject(
                    "SELECT (SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_state = 'LOCK WAIT')"
                    + " + (SELECT COUNT(*) FROM information_schema.processlist"
                    + "    WHERE user <> 'root' AND command = 'Query' AND time >= 1 AND info IS NOT NULL)", Long.class);
            if (waiting != null && waiting > 0) return future;
            if (future.isDone()) break;
            Thread.sleep(20);
        }
        throw new AssertionError("나중 트랜잭션이 락을 기다리지 않았다(먼저 끝났거나 시간 초과): " + describe(future)
                + "\n세션: " + rootJdbc.queryForList("SELECT id, command, time, state, LEFT(info, 120) AS info "
                + "FROM information_schema.processlist WHERE command <> 'Sleep' AND user <> 'root'")
                + "\n트랜잭션: " + rootJdbc.queryForList("SELECT trx_state, trx_query FROM information_schema.innodb_trx"));
    }

    private static String describe(CompletableFuture<Void> future) {
        if (!future.isDone()) return "아직 실행 중";
        try { future.get(); return "성공으로 끝남"; } catch (Exception e) { return e.toString(); }
    }

    private static Throwable failureOf(CompletableFuture<Void> future) throws Exception {
        try {
            future.get(10, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        }
    }

    private static void assertErrorCode(Throwable error, ErrorCode expected) {
        assertThat(error).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) error).getErrorCode()).isEqualTo(expected);
    }

    // =====================================================================
    // 1·2. 일정 삭제 vs 동행글 작성
    // =====================================================================

    @Test
    void 동행글_작성이_먼저면_나중에_그_날짜를_지우려는_관리자는_기다렸다가_동행_409를_받는다() throws Exception {
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        long dec6 = scheduleId(concert, DEC_6);
        CompanionRequestDto request = companionRequest(concert, dec6);
        User writer = user();

        Holder writing = new Holder(v -> companionService.createCompanion(writer.getId(), request)).started();
        CompletableFuture<Void> removing = startBlocked(() -> keepOnly(concert, DEC_5));
        writing.commit();

        assertErrorCode(failureOf(removing), ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
        assertThat(count("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = ?", concert.getId())).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM companion_posts WHERE schedule_id = ?", dec6)).isEqualTo(1);
    }

    @Test
    void 동행글_작성이_취소되면_기다리던_관리자의_날짜_삭제는_성공한다() throws Exception {
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        CompanionRequestDto request = companionRequest(concert, scheduleId(concert, DEC_6));
        User writer = user();

        Holder writing = new Holder(v -> companionService.createCompanion(writer.getId(), request)).started();
        CompletableFuture<Void> removing = startBlocked(() -> keepOnly(concert, DEC_5));
        writing.rollback();

        assertThat(failureOf(removing)).isNull();
        assertThat(count("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = ?", concert.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM companion_posts")).isZero();
    }

    @Test
    void 날짜_삭제가_먼저면_그_날짜로_동행글을_쓰던_사람은_기다렸다가_일정_400을_받는다() throws Exception {
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        CompanionRequestDto request = companionRequest(concert, scheduleId(concert, DEC_6));
        User writer = user();

        Holder removing = new Holder(v -> keepOnly(concert, DEC_5)).started();
        CompletableFuture<Void> writing = startBlocked(() -> companionService.createCompanion(writer.getId(), request));
        removing.commit();

        assertErrorCode(failureOf(writing), ErrorCode.INVALID_CONCERT_SCHEDULE);
        assertThat(count("SELECT COUNT(*) FROM companion_posts")).isZero();
        assertThat(count("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = ?", concert.getId())).isEqualTo(1);
    }

    @Test
    void 날짜_삭제가_취소되면_기다리던_동행글_작성은_성공한다() throws Exception {
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        long dec6 = scheduleId(concert, DEC_6);
        CompanionRequestDto request = companionRequest(concert, dec6);
        User writer = user();

        Holder removing = new Holder(v -> keepOnly(concert, DEC_5)).started();
        CompletableFuture<Void> writing = startBlocked(() -> companionService.createCompanion(writer.getId(), request));
        removing.rollback();

        assertThat(failureOf(writing)).isNull();
        assertThat(count("SELECT COUNT(*) FROM companion_posts WHERE schedule_id = ?", dec6)).isEqualTo(1);
    }

    // =====================================================================
    // 3·4. 일정 삭제 vs 라인업 등록
    // =====================================================================

    @Test
    void 라인업_등록이_먼저면_나중에_그_날짜를_지우려는_관리자는_기다렸다가_라인업_409를_받는다() throws Exception {
        Concert festival = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        long dec6 = scheduleId(festival, DEC_6);
        Artist artist = artist();

        Holder adding = new Holder(v -> lineupService.add(festival.getId(),
                new LineupAddRequest(dec6, List.of(artist.getId()), null, null, null))).started();
        CompletableFuture<Void> removing = startBlocked(() -> keepOnly(festival, DEC_5));
        adding.commit();

        assertErrorCode(failureOf(removing), ErrorCode.CONCERT_SCHEDULE_HAS_LINEUP);
        assertThat(count("SELECT COUNT(*) FROM performance_schedules WHERE schedule_id = ?", dec6)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = ?", festival.getId())).isEqualTo(2);
    }

    @Test
    void 날짜_삭제가_먼저면_그_날짜로_라인업을_등록하던_관리자는_기다렸다가_일정_400을_받는다() throws Exception {
        Concert festival = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        long dec6 = scheduleId(festival, DEC_6);
        Artist artist = artist();

        Holder removing = new Holder(v -> keepOnly(festival, DEC_5)).started();
        CompletableFuture<Void> adding = startBlocked(() -> lineupService.add(festival.getId(),
                new LineupAddRequest(dec6, List.of(artist.getId()), null, null, null)));
        removing.commit();

        assertErrorCode(failureOf(adding), ErrorCode.INVALID_CONCERT_SCHEDULE);
        assertThat(count("SELECT COUNT(*) FROM performances")).isZero();
        assertThat(count("SELECT COUNT(*) FROM performance_schedules")).isZero();
    }

    // =====================================================================
    // 5~9. 두 관리자의 일정 목록 동시 수정 (공연 행 쓰기 락)
    // =====================================================================

    /** 시작일·종료일이 DB에 있는 일정의 첫날·마지막 날과 같다(일정이 없으면 둘 다 비어 있다). */
    private void assertPeriodMatchesSchedules(Concert concert) {
        Map<String, Object> actual = jdbc.queryForMap("SELECT start_date, end_date FROM concerts WHERE id = ?", concert.getId());
        Map<String, Object> expected = jdbc.queryForMap(
                "SELECT MIN(show_date) AS start_date, MAX(show_date) AS end_date FROM concert_schedules WHERE concert_id = ?",
                concert.getId());
        assertThat(String.valueOf(actual.get("start_date"))).isEqualTo(String.valueOf(expected.get("start_date")));
        assertThat(String.valueOf(actual.get("end_date"))).isEqualTo(String.valueOf(expected.get("end_date")));
    }

    private List<LocalDate> schedulesOf(Concert concert) {
        return jdbc.queryForList("SELECT show_date FROM concert_schedules WHERE concert_id = ? ORDER BY show_date",
                LocalDate.class, concert.getId());
    }

    @Test
    void 두_관리자가_서로_다른_날짜를_동시에_고쳐도_나중_수정은_앞_수정을_본_뒤_반영되어_일정과_시작일_종료일이_일치한다() throws Exception {
        // 락 전에는 B가 A의 커밋 전 일정을 읽어 종료일이 12/5로 남고 일정에는 12/12가 남았다(일정과 어긋남) - 회귀 테스트
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);

        // A: 12/12 추가(커밋 전). B: 같은 화면을 보던 관리자가 12/5만 남긴다
        Holder adding = new Holder(v -> keepOnly(concert, DEC_5, DEC_6, DEC_12)).started();
        CompletableFuture<Void> removing = startBlocked(() -> keepOnly(concert, DEC_5)); // 공연 행 락을 기다린다
        adding.commit();
        assertThat(failureOf(removing)).isNull();

        // B는 A가 더한 12/12까지 본 뒤 자기 목록(12/5)으로 맞춘다 - 오래된 화면 기준 덮어쓰기는 허용된 제약
        assertThat(schedulesOf(concert)).containsExactly(DEC_5);
        assertPeriodMatchesSchedules(concert);
    }

    @Test
    void 두_관리자가_같은_날짜를_동시에_추가해도_중복_없이_둘_다_성공한다() throws Exception {
        // 락 전에는 나중 요청이 유니크 위반(uq_concert_schedule_date)으로 실패했다. 이제는 앞 수정을 본 뒤라 바꿀 것이 없다
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5);

        Holder first = new Holder(v -> keepOnly(concert, DEC_5, DEC_12)).started();
        CompletableFuture<Void> second = startBlocked(() -> keepOnly(concert, DEC_5, DEC_12));
        first.commit();

        assertThat(failureOf(second)).isNull();
        assertThat(schedulesOf(concert)).containsExactly(DEC_5, DEC_12);
        assertPeriodMatchesSchedules(concert);
    }

    @Test
    void 먼저_시작한_수정이_롤백되면_기다리던_수정은_롤백_전_일정을_기준으로_반영된다() throws Exception {
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        long dec5 = scheduleId(concert, DEC_5);

        Holder adding = new Holder(v -> keepOnly(concert, DEC_5, DEC_6, DEC_12)).started();
        CompletableFuture<Void> removing = startBlocked(() -> keepOnly(concert, DEC_5));
        adding.rollback();

        assertThat(failureOf(removing)).isNull();
        assertThat(schedulesOf(concert)).containsExactly(DEC_5);
        assertThat(scheduleId(concert, DEC_5)).isEqualTo(dec5);                 // 남은 날짜의 일정 ID는 그대로
        assertPeriodMatchesSchedules(concert);
    }

    @Test
    void 서로_다른_공연의_수정은_서로_기다리지_않는다() throws Exception {
        Concert locked = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        Concert other = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);

        Holder holding = new Holder(v -> keepOnly(locked, DEC_5, DEC_6, DEC_12)).started(); // locked 공연의 락을 쥐고 있다
        CompletableFuture<Void> editingOther = CompletableFuture.runAsync(() -> keepOnly(other, DEC_5));

        editingOther.get(5, TimeUnit.SECONDS);                                  // 기다리지 않고 끝난다(락 대기 시간 초과 없음)
        assertThat(schedulesOf(other)).containsExactly(DEC_5);
        assertPeriodMatchesSchedules(other);
        holding.commit();
        assertThat(schedulesOf(locked)).containsExactly(DEC_5, DEC_6, DEC_12);
    }

    @Test
    void 락을_얻은_뒤_실패한_수정은_롤백되며_락을_풀어_다음_수정이_기다리지_않는다() throws Exception {
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        User writer = user();
        companionService.createCompanion(writer.getId(), companionRequest(concert, scheduleId(concert, DEC_6)));

        // 락을 얻은 뒤(첫 문장) 참조 검사에서 409 - 트랜잭션이 롤백되며 락이 풀린다
        assertThatThrownBy(() -> keepOnly(concert, DEC_5)).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
        assertThat(rootJdbc.queryForObject("SELECT COUNT(*) FROM information_schema.innodb_trx", Long.class)).isZero();

        CompletableFuture<Void> next = CompletableFuture.runAsync(() -> keepOnly(concert, DEC_5, DEC_6, DEC_12));
        next.get(5, TimeUnit.SECONDS);
        assertThat(schedulesOf(concert)).containsExactly(DEC_5, DEC_6, DEC_12);
        assertPeriodMatchesSchedules(concert);
    }

    // =====================================================================
    // 10~13. 락을 쓰지 않는 다른 공연 쓰기 (@DynamicUpdate)
    // =====================================================================

    private static final String POSTER = "https://poster-new";
    private static final LocalDateTime NOTIFY_NOW = LocalDateTime.of(2026, 11, 1, 12, 0);

    /** 실제 포스터 업로드 엔드포인트. 공연 저장소만 진짜이고 S3는 주소만 돌려준다(나머지 의존성은 이 메서드가 쓰지 않는다). */
    private AdminController adminController() throws Exception {
        S3StorageService s3 = mock(S3StorageService.class);
        when(s3.uploadPublic(eq("concerts"), anyLong(), any())).thenReturn(POSTER);
        Constructor<?> constructor = AdminController.class.getDeclaredConstructors()[0];
        Object[] args = java.util.Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == ConcertRepository.class ? concertRepository
                        : type == S3StorageService.class ? s3 : mock(type))
                .toArray();
        return (AdminController) constructor.newInstance(args);
    }

    /** 포스터 업로드를 한 트랜잭션으로(엔드포인트의 @Transactional과 같은 경계) 실행하고 커밋 전에 멈춘다. */
    private Holder uploadingPoster(Concert concert) throws Exception {
        AdminController controller = adminController();
        MockMultipartFile image = new MockMultipartFile("image", "p.png", "image/png", new byte[]{1});
        return new Holder(v -> controller.uploadConcertPoster(concert.getId(), image));
    }

    /** 새 공연 알림 대상이 되도록 공개 시각을 NOTIFY_NOW 2시간 전으로 둔다(대상: 1~24시간 전 공개, 아직 안 알림, 안 끝남). */
    private Concert notifiable(Concert concert) {
        jdbc.update("UPDATE concerts SET published_at = ? WHERE id = ?", NOTIFY_NOW.minusHours(2), concert.getId());
        return concert;
    }

    private Holder claimingNotification() {
        return new Holder(v -> assertThat(newConcertNotificationService.claimDueConcerts(NOTIFY_NOW)).hasSize(1));
    }

    /** 실행된 concerts UPDATE가 어드민 일정 수정(종료일만)과 그 쓰기(column만) 두 개뿐이다 - 어느 쪽도 다른 컬럼을 쓰지 않는다. */
    private void assertConcertUpdatesOnly(String column) {
        assertThat(SqlRecorder.startingWith("update concerts set")).containsExactlyInAnyOrder(
                "update concerts set end_date=? where id=?",
                "update concerts set " + column + "=? where id=?");
    }

    @Test
    void 포스터_업로드가_먼저_읽고_일정_수정이_먼저_커밋돼도_포스터는_바뀐_컬럼만_써서_새_일정의_시작일_종료일이_남는다() throws Exception {
        // @DynamicUpdate 전에는 포스터 UPDATE가 읽어 둔 예전 종료일(12/6)을 다시 썼다 - 회귀 테스트
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        SqlRecorder.clear();

        Holder poster = uploadingPoster(concert).started();                     // 읽고 포스터만 바꿨다(커밋 전, 락 없음)
        keepOnly(concert, DEC_5, DEC_6, DEC_12);                               // 일정 수정은 기다리지 않고 커밋
        poster.commit();

        assertThat(schedulesOf(concert)).containsExactly(DEC_5, DEC_6, DEC_12);
        assertPeriodMatchesSchedules(concert);                                  // 종료일 12/12
        assertThat(jdbc.queryForObject("SELECT poster_url FROM concerts WHERE id = ?", String.class, concert.getId()))
                .isEqualTo(POSTER);
        assertConcertUpdatesOnly("poster_url");                                 // 실제 SQL: poster_url만
    }

    @Test
    void 일정_수정이_락을_쥔_동안_포스터를_올리면_커밋이_기다렸다가_포스터만_써서_둘_다_남는다() throws Exception {
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        SqlRecorder.clear();

        Holder editing = new Holder(v -> keepOnly(concert, DEC_5, DEC_6, DEC_12)).started(); // 공연 행 락
        Holder poster = uploadingPoster(concert).started();                     // 락 없는 읽기라 기다리지 않는다(예전 값을 읽음)
        CompletableFuture<Void> posterCommit = awaitLockWait(poster.commitLater()); // 커밋의 UPDATE가 행 락을 기다린다
        editing.commit();
        assertThat(failureOf(posterCommit)).isNull();

        assertThat(schedulesOf(concert)).containsExactly(DEC_5, DEC_6, DEC_12);
        assertPeriodMatchesSchedules(concert);
        assertThat(jdbc.queryForObject("SELECT poster_url FROM concerts WHERE id = ?", String.class, concert.getId()))
                .isEqualTo(POSTER);
        assertConcertUpdatesOnly("poster_url");
    }

    @Test
    void 새_공연_알림이_먼저_읽고_일정_수정이_먼저_커밋돼도_알림은_처리_시각만_써서_새_일정의_시작일_종료일이_남는다() throws Exception {
        Concert concert = notifiable(concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6));
        SqlRecorder.clear();

        Holder notifying = claimingNotification().started();                    // 대상을 읽고 처리 시각을 표시(커밋 전)
        keepOnly(concert, DEC_5, DEC_6, DEC_12);
        notifying.commit();

        assertThat(schedulesOf(concert)).containsExactly(DEC_5, DEC_6, DEC_12);
        assertPeriodMatchesSchedules(concert);
        assertThat(jdbc.queryForObject("SELECT new_concert_notified_at FROM concerts WHERE id = ?", LocalDateTime.class,
                concert.getId())).isEqualTo(NOTIFY_NOW);
        assertConcertUpdatesOnly("new_concert_notified_at");                    // 실제 SQL: 처리 시각만
    }

    @Test
    void 일정_수정이_락을_쥔_동안_새_공연_알림을_처리하면_커밋이_기다렸다가_처리_시각만_써서_둘_다_남는다() throws Exception {
        Concert concert = notifiable(concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6));
        SqlRecorder.clear();

        Holder editing = new Holder(v -> keepOnly(concert, DEC_5, DEC_6, DEC_12)).started();
        Holder notifying = claimingNotification().started();
        CompletableFuture<Void> notifyCommit = awaitLockWait(notifying.commitLater());
        editing.commit();
        assertThat(failureOf(notifyCommit)).isNull();

        assertThat(schedulesOf(concert)).containsExactly(DEC_5, DEC_6, DEC_12);
        assertPeriodMatchesSchedules(concert);
        assertThat(jdbc.queryForObject("SELECT new_concert_notified_at FROM concerts WHERE id = ?", LocalDateTime.class,
                concert.getId())).isEqualTo(NOTIFY_NOW);
        assertConcertUpdatesOnly("new_concert_notified_at");
    }

    @Test
    void 어드민_일정_수정의_UPDATE도_바뀐_컬럼만_쓴다() throws Exception {
        Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
        SqlRecorder.clear();

        keepOnly(concert, DEC_5, DEC_6, DEC_12);                               // 종료일만 바뀐다

        assertThat(SqlRecorder.startingWith("update concerts set")).containsExactly("update concerts set end_date=? where id=?");
    }

    @Test
    void 일정_삭제와_동행글_작성이_겹쳐도_지워진_일정을_가리키는_글은_남지_않는다() throws Exception {
        // 위 순서를 정한 테스트들 외에, 정말로 동시에 20번 시작해 어떤 순서가 되든 데이터가 어긋나지 않는지 본다
        for (int i = 0; i < 20; i++) {
            cleanUp();
            Concert concert = concert(ConcertCategory.FESTIVAL, DEC_5, DEC_6);
            CompanionRequestDto request = companionRequest(concert, scheduleId(concert, DEC_6));
            User writer = user();
            CountDownLatch go = new CountDownLatch(1);
            CompletableFuture<Void> writing = CompletableFuture.runAsync(() -> {
                await(go);
                companionService.createCompanion(writer.getId(), request);
            });
            CompletableFuture<Void> removing = CompletableFuture.runAsync(() -> {
                await(go);
                keepOnly(concert, DEC_5);
            });
            go.countDown();
            Throwable writeError = failureOf(writing);
            Throwable removeError = failureOf(removing);

            // 둘 중 정확히 하나만 성공하고, 실패한 쪽은 정해진 오류다
            assertThat(writeError == null ^ removeError == null).as("회차 %d: 작성=%s, 삭제=%s", i, writeError, removeError).isTrue();
            if (writeError != null) assertErrorCode(writeError, ErrorCode.INVALID_CONCERT_SCHEDULE);
            if (removeError != null) assertErrorCode(removeError, ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
            assertThat(count("SELECT COUNT(*) FROM companion_posts cp LEFT JOIN concert_schedules cs ON cs.id = cp.schedule_id "
                    + "WHERE cs.id IS NULL")).isZero();
        }
    }
}
