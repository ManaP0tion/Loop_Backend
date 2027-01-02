package com.loop.loop_backend.Concert.migration;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.ConcertImport.migration.KopisShowtimeBackfill;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.support.MySqlJpaTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * 공연 일정 구조 변경의 데이터 이관(STEP 7)을 MySQL 8.0에서 실제 스크립트로 검증한다.
 *
 * 준비: 새 코드(엔티티)가 만든 스키마를 "목표 구조"로 기록하고, 바뀐 테이블만 옛 구조(legacy-schema.sql)로 되돌려
 *       옛 데이터를 넣는다. 운영 DB의 실제 DDL이 아니라 옛 엔티티 정의를 재현한 것이다(README '확인하지 못한 것').
 * 검증: ops/concert-schedules-migration/*.sql을 그대로 문장 단위로 실행하고 결과 행(PASS/FAIL·건수)을 본다.
 *   - 정상 이관: 날짜·시각·라인업 출연일·동행 관람일 보존, 단독 공연 미연결, 시작일·종료일 정합, 목표 구조와 같음, 새 코드 동작
 *   - KOPIS 시각 보정: 대상 공연만, 비어 있는 시각만, 다시 실행해도 변화 없음
 *   - 이상 데이터: 사전 확인이 잡고, 그대로 진행하면 관문(30·40)에서 멈추며, 옛 데이터는 그대로
 *   - 되돌리기: 서비스 전(99) / 서비스 후(95a·95b → 99)
 *   - PM 분석 View: 설치 스크립트가 이관된 DB에서 동작하고 이관 전 값과 같다
 *
 * 다른 MySQL 테스트와 섞이지 않게 같은 컨테이너의 별도 DB(loop_migration)를 root로 쓴다.
 */
@Tag("mysql")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(KopisShowtimeBackfill.class)
class ConcertScheduleMigrationMySqlTest {

    private static final String DB = "loop_migration";
    private static final Path SCRIPTS = Path.of("ops/concert-schedules-migration");
    private static final Path PM_SCRIPTS = Path.of("ops/pm-analytics/sql");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        var mysql = MySqlJpaTestSupport.MYSQL;
        registry.add("spring.datasource.url", () -> "jdbc:mysql://" + mysql.getHost() + ":" + mysql.getMappedPort(3306)
                + "/" + DB + "?createDatabaseIfNotExist=true&allowMultiQueries=false");
        registry.add("spring.datasource.username", () -> "root");
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    }

    @Autowired private DataSource dataSource;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private KopisShowtimeBackfill backfill;
    @Autowired private ConcertRepository concertRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private CompanionPostRepository companionPostRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ArtistRepository artistRepository;

    /** 새 코드가 만든 목표 구조. 처음 한 번 기록한다. */
    private static Set<String> targetStructure;
    /** 옛 구조(목표 구조에서 바뀐 테이블만 되돌린 것). */
    private static Set<String> legacyStructure;

    private JdbcTemplate jdbc;
    private int seq;

    @BeforeEach
    void resetToLegacy() throws IOException {
        jdbc = new JdbcTemplate(dataSource);
        if (targetStructure == null) targetStructure = structure();
        truncateAll();
        // 옛 테이블·watch_day·옛 유니크를 먼저 만든다(없을 때만) - 99는 옛 유니크가 user_id FK를 받치고 있어야
        // 새 유니크를 지울 수 있다(운영에서는 정리 90 전까지 옛 유니크가 남아 있다)
        run(Path.of("src/test/resources/concert-schedules-migration/legacy-schema.sql"));
        run(SCRIPTS.resolve("99-rollback-before-open.sql"));           // 앞 테스트가 이관했으면 신규 구조를 지운다
        if (legacyStructure == null) legacyStructure = structure();
        assertThat(structure()).isEqualTo(legacyStructure);
    }

    // =====================================================================
    // 1. 정상 이관
    // =====================================================================

    @Test
    void 정상_데이터는_날짜_시각_출연일_관람일을_보존하며_목표_구조로_이관된다() throws IOException {
        Legacy legacy = normalLegacyData();
        Set<String> legacySnapshot = legacyDataSnapshot();

        // 00 사전 확인: 막는 데이터 없음, 옮겨지지 않는 데이터는 기간 밖 시각 행 1건(R1)과 같은 시각 중복 1건(R3)
        List<Map<String, Object>> pre = run(SCRIPTS.resolve("00-precheck.sql"));
        assertThat(severity(pre, "BLOCK")).allSatisfy(r -> assertThat(cnt(r)).as(r.get("check_id").toString()).isZero());
        assertThat(cntOf(pre, "R1")).isEqualTo(1);
        assertThat(cntOf(pre, "R3")).isEqualTo(1);
        assertThat(cntOf(pre, "R4")).isEqualTo(1);   // 단독 공연 DAY 1 행(연결하지 않음)
        assertThat(cntOf(pre, "I4")).isEqualTo(10);  // 만들어질 일정 수: 2 + 3 + 3 + 1 + 1
        assertThat(cntOf(pre, "I6")).isEqualTo(2);   // KOPIS 보정 대상: C2, C6

        run(SCRIPTS.resolve("10-schema.sql"));
        run(SCRIPTS.resolve("20-data.sql"));

        // 30 데이터 검증: 모두 PASS, 수치는 사전 확인과 같다
        List<Map<String, Object>> verify = run(SCRIPTS.resolve("30-verify-data.sql"));
        assertAllPass(verify);
        assertThat(cntOf(verify, "I4")).isEqualTo(10);
        assertThat(cntOf(verify, "I6")).isEqualTo(2);
        assertThat(cntOf(verify, "I10")).isEqualTo(4);  // 페스티벌 출연 DAY 행 = 출연 일정 연결

        run(SCRIPTS.resolve("40-constraints.sql"));
        assertAllPass(run(SCRIPTS.resolve("50-verify-schema.sql")));
        assertAllPass(run(SCRIPTS.resolve("30-verify-data.sql")));   // 제약을 건 뒤에도 같다

        // 구조: 목표 구조 + 정리(90) 전까지 남기는 옛 구조만 다르다 → 새 코드가 ddl-auto: update로 떠도 바꿀 것이 없다
        assertThat(withoutLegacyLeftovers(structure())).isEqualTo(targetStructure);
        // 옛 데이터는 한 행도 바뀌지 않았다(구버전으로 돌아갈 수 있다)
        assertThat(legacyDataSnapshot()).isEqualTo(legacySnapshot);

        // KOPIS 공연 시각 보정: 대상(C2·C6) 중 시각이 비어 있는 날만. 관리자가 먼저 넣은 값(C2 11/28 20:00)은 덮어쓰지 않는다
        jdbc.update("UPDATE concert_schedules SET start_time = '20:00:00' WHERE concert_id = ? AND show_date = '2026-11-28'", legacy.c2);
        KopisShowtimeBackfill.Result first = backfill.run();
        assertThat(first).isEqualTo(new KopisShowtimeBackfill.Result(2, 1));    // C2 11/29 일요일만 채워진다
        assertThat(times(legacy.c2)).containsExactly(
                tuple(LocalDate.of(2026, 11, 27), null),                           // 금요일 - 안내 없음
                tuple(LocalDate.of(2026, 11, 28), LocalTime.of(20, 0)),            // 먼저 있던 값 유지(KOPIS는 19:00)
                tuple(LocalDate.of(2026, 11, 29), LocalTime.of(17, 0)));           // 일요일(17:00)
        assertThat(times(legacy.c6)).extracting(t -> t.toList().get(1)).containsOnlyNulls(); // 안내 없음
        assertThat(backfill.run()).isEqualTo(new KopisShowtimeBackfill.Result(0, 0)); // 다시 실행해도 변화 없음
        assertAllPass(run(SCRIPTS.resolve("60-verify-kopis.sql")));

        // 새 코드로 읽기: 이관 전 날짜·시각·출연일·관람일이 그대로 보인다
        newCodeSeesLegacyValues(legacy);

        // 정리(90) 뒤에는 목표 구조와 완전히 같다
        run(SCRIPTS.resolve("90-cleanup.sql"));
        assertThat(structure()).isEqualTo(targetStructure);
        newCodeSeesLegacyValues(legacy);
    }

    private void newCodeSeesLegacyValues(Legacy legacy) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Concert c1 = concertRepository.findById(legacy.c1).orElseThrow();
            assertThat(c1.getSchedules()).extracting(ConcertSchedule::getDate, ConcertSchedule::getStartTime).containsExactly(
                    tuple(LocalDate.of(2026, 12, 5), LocalTime.of(18, 0)), tuple(LocalDate.of(2026, 12, 6), null));
            assertThat(c1.getStartDate()).isEqualTo(LocalDate.of(2026, 12, 5));
            assertThat(c1.getEndDate()).isEqualTo(LocalDate.of(2026, 12, 6));

            Concert festival = concertRepository.findById(legacy.c3).orElseThrow();
            assertThat(festival.getSchedules()).extracting(ConcertSchedule::getDate, ConcertSchedule::getStartTime)
                    .containsExactly(tuple(LocalDate.of(2026, 11, 20), LocalTime.of(12, 0)),
                            tuple(LocalDate.of(2026, 11, 21), LocalTime.of(12, 0)),
                            tuple(LocalDate.of(2026, 11, 22), null));               // 기간 밖 11/25 행은 옮기지 않았다

            Performance multiDay = performanceRepository.findById(legacy.p2).orElseThrow();
            assertThat(multiDay.showDates()).containsExactly(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 22));
            assertThat(multiDay.dayNumbers()).containsExactly(1, 3);
            assertThat(performanceRepository.findById(legacy.p3).orElseThrow().dayNumbers()).containsExactly(2);
            assertThat(performanceRepository.findById(legacy.p1).orElseThrow().getSchedules()).isEmpty(); // 단독 공연

            for (Map.Entry<Long, LocalDate> e : legacy.watchDates.entrySet()) {
                CompanionPost post = companionPostRepository.findById(e.getKey()).orElseThrow();
                assertThat(post.getWatchDate()).as("post %d", e.getKey()).isEqualTo(e.getValue());
                assertThat(post.getWatchDay()).isEqualTo(legacy.watchDays.get(e.getKey()));
            }
        });
        // 새 코드로 쓰기: 새 관람일 글 저장, 참조 중인 일정 삭제는 DB가 막는다
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Concert c1 = concertRepository.findById(legacy.c1).orElseThrow();
            companionPostRepository.saveAndFlush(CompanionPost.builder().user(newUser()).concert(c1)
                    .schedule(c1.getSchedules().get(1)).activities(Set.of(CompanionActivity.MEAL)).build());
        });
        Long referenced = jdbc.queryForObject(
                "SELECT schedule_id FROM companion_posts WHERE concert_id = ? ORDER BY id LIMIT 1", Long.class, legacy.c1);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM concert_schedules WHERE id = ?", referenced))
                .hasMessageContaining(CompanionPost.FK_SCHEDULE);
        jdbc.update("DELETE FROM companion_posts WHERE id > ?", legacy.lastPostId); // 다음 검증을 위해 새 글은 지운다
    }

    // =====================================================================
    // 2. 이상 데이터
    // =====================================================================

    @Test
    void 사전_확인은_이관을_막는_데이터를_잡고_그대로_진행하면_관문에서_멈추며_옛_데이터는_그대로다() throws IOException {
        long user = newUser().getId();
        long artist = newArtist().getId();
        long startOnly = concert("B1 시작일만", "STAGE", "2026-12-01", null, null);
        long reversed = concert("B2 역전", "STAGE", "2026-12-05", "2026-12-01", null);
        long conflicting = concert("B4 다른 시각", "STAGE", "2026-12-10", "2026-12-10", null);
        showtime(conflicting, "2026-12-10", "18:00:00");
        showtime(conflicting, "2026-12-10", "19:00:00");
        long festival = concert("B5 DAY 밖", "FESTIVAL", "2026-11-20", "2026-11-22", null);
        long lineup = performance(festival, artist, false);
        performanceDay(lineup, 5);
        long twoDays = concert("B6 DAY 밖 동행", "STAGE", "2026-12-20", "2026-12-21", null);
        companion(user, twoDays, "DAY4");
        companion(newUser().getId(), startOnly, "DAY1");  // 날짜를 정할 수 없는 공연의 동행글도 B6
        Set<String> legacySnapshot = legacyDataSnapshot();

        List<Map<String, Object>> pre = run(SCRIPTS.resolve("00-precheck.sql"));
        assertThat(cntOf(pre, "B1")).isEqualTo(1);
        assertThat(cntOf(pre, "B2")).isEqualTo(1);
        assertThat(cntOf(pre, "B4")).isEqualTo(1);
        assertThat(cntOf(pre, "B5")).isEqualTo(1);
        assertThat(cntOf(pre, "B6")).isEqualTo(2);
        // 상세 목록에 대상이 나온다(보고서에 붙인다)
        assertThat(pre).anySatisfy(r -> assertThat(r).containsEntry("check_id", "B1").containsEntry("concert_id", startOnly));
        assertThat(pre).anySatisfy(r -> assertThat(r).containsEntry("check_id", "B2").containsEntry("concert_id", reversed));

        // README는 BLOCK이 0이 아니면 멈추라고 한다. 그래도 진행하면: 30에서 FAIL, 40의 NOT NULL에서 멈춘다
        run(SCRIPTS.resolve("10-schema.sql"));
        run(SCRIPTS.resolve("20-data.sql"));
        List<Map<String, Object>> verify = run(SCRIPTS.resolve("30-verify-data.sql"));
        assertThat(verify).filteredOn(r -> r.containsKey("result") && r.get("check_id").toString().startsWith("V10"))
                .singleElement().satisfies(r -> {
                    assertThat(r.get("result")).isEqualTo("FAIL");
                    assertThat(cnt(r)).isEqualTo(2);
                });
        assertThatThrownBy(() -> run(SCRIPTS.resolve("40-constraints.sql"))).hasMessageContaining("Invalid use of NULL value");

        // 이관 스크립트는 옛 데이터를 지우거나 고치지 않았다 → 되돌리면 이관 전 그대로
        assertThat(legacyDataSnapshot()).isEqualTo(legacySnapshot);
        run(SCRIPTS.resolve("99-rollback-before-open.sql"));
        assertThat(structure()).isEqualTo(legacyStructure);
        assertThat(legacyDataSnapshot()).isEqualTo(legacySnapshot);
    }

    // =====================================================================
    // 3. 되돌리기
    // =====================================================================

    @Test
    void 합의해서_05로_날짜를_고친_뒤_이관했다가_99로_되돌리면_고치기_전_날짜로_돌아온다() throws IOException {
        long startOnly = concert("시작일만", "STAGE", "2026-12-01", null, null);
        assertThat(cntOf(run(SCRIPTS.resolve("00-precheck.sql")), "B1")).isEqualTo(1);

        // 합의: 시작일만 있는 공연을 하루 공연으로(템플릿에 id와 수정 문장을 채워 실행)
        String fix = Files.readString(SCRIPTS.resolve("05-fix-dates-template.sql"))
                .replace("/* 합의한 공연 id */ -1", String.valueOf(startOnly))
                .replace("-- UPDATE concerts SET end_date = start_date", "UPDATE concerts SET end_date = start_date");
        Path filled = Path.of("build/tmp/05-fix-dates.sql");
        Files.writeString(filled, fix);
        run(filled);
        assertThat(cntOf(run(SCRIPTS.resolve("00-precheck.sql")), "B1")).isZero();

        migrateAll();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM concert_schedules WHERE concert_id = ?", Long.class, startOnly))
                .isEqualTo(1);

        run(SCRIPTS.resolve("99-rollback-before-open.sql"));
        Map<String, Object> dates = jdbc.queryForMap("SELECT start_date, end_date FROM concerts WHERE id = ?", startOnly);
        assertThat(dates.get("start_date").toString()).isEqualTo("2026-12-01");
        assertThat(dates.get("end_date")).isNull();                       // 고치기 전 값
        assertThat(structure()).isEqualTo(legacyStructure);               // 백업 표도 지워졌다
    }

    @Test
    void 서비스를_열기_전이면_99로_옛_구조와_데이터가_그대로_돌아온다() throws IOException {
        normalLegacyData();
        Set<String> legacySnapshot = legacyDataSnapshot();
        migrateAll();
        backfill.run();

        run(SCRIPTS.resolve("99-rollback-before-open.sql"));
        assertThat(structure()).isEqualTo(legacyStructure);
        assertThat(legacyDataSnapshot()).isEqualTo(legacySnapshot);
        run(SCRIPTS.resolve("99-rollback-before-open.sql"));    // 다시 실행해도 된다
        assertThat(structure()).isEqualTo(legacyStructure);
    }

    @Test
    void 서비스를_연_뒤에는_95로_새_데이터를_옛_구조에_옮기고_표현할_수_없으면_멈춘다() throws IOException {
        Legacy legacy = normalLegacyData();
        migrateAll();
        backfill.run();
        // 새 코드가 쓴 데이터: C1 12/6 시각 변경, C1 12/6 관람 새 동행글, 페스티벌 새 라인업(11/21, 노출 순서 999)
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Concert c1 = concertRepository.findById(legacy.c1).orElseThrow();
            c1.replaceSchedules(List.of(new ConcertSchedule.Slot(LocalDate.of(2026, 12, 5), LocalTime.of(18, 0)),
                    new ConcertSchedule.Slot(LocalDate.of(2026, 12, 6), LocalTime.of(17, 30))));
            companionPostRepository.save(CompanionPost.builder().user(newUser()).concert(c1)
                    .schedule(c1.getSchedules().get(1)).activities(Set.of(CompanionActivity.MEAL)).build());
            Concert festival = concertRepository.findById(legacy.c3).orElseThrow();
            performanceRepository.save(Performance.builder().concert(festival).artist(newArtist())
                    .schedule(festival.getSchedules().get(1)).displayOrder(999).build());
        });

        assertAllPass(run(SCRIPTS.resolve("95a-reverse-sync-check.sql")));
        run(SCRIPTS.resolve("95b-reverse-sync-apply.sql"));
        run(SCRIPTS.resolve("99-rollback-before-open.sql"));
        assertThat(structure()).isEqualTo(legacyStructure);

        // 구버전이 읽는 값
        assertThat(jdbc.queryForObject("SELECT start_time FROM concert_showtimes WHERE concert_id = ? AND show_date = '2026-12-06'",
                LocalTime.class, legacy.c1)).isEqualTo(LocalTime.of(17, 30));
        assertThat(jdbc.queryForList("SELECT watch_day FROM companion_posts WHERE concert_id = ? ORDER BY id", String.class, legacy.c1))
                .containsExactly("DAY1", "DAY2", "DAY2");
        assertThat(jdbc.queryForList("SELECT pd.day_no FROM performance_days pd JOIN performances p ON p.id = pd.performance_id "
                + "WHERE p.concert_id = ? AND p.display_order = 999", Integer.class, legacy.c3)).containsExactly(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM concert_showtimes WHERE concert_id = ? AND show_date = '2026-11-25'",
                Long.class, legacy.c3)).isEqualTo(1);    // 기간 밖 옛 행은 지우지 않았다
    }

    @Test
    void 이어지지_않은_공연이_생겼으면_95a가_FAIL이고_옮기지_않는다() throws IOException {
        Legacy legacy = normalLegacyData();
        migrateAll();
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                concertRepository.findById(legacy.c4).orElseThrow().replaceSchedules(List.of(
                        new ConcertSchedule.Slot(LocalDate.of(2027, 1, 5), null),
                        new ConcertSchedule.Slot(LocalDate.of(2027, 1, 12), null))));

        List<Map<String, Object>> check = run(SCRIPTS.resolve("95a-reverse-sync-check.sql"));

        assertThat(check).filteredOn(r -> r.get("check_id").toString().startsWith("RS1"))
                .singleElement().satisfies(r -> assertThat(r.get("result")).isEqualTo("FAIL"));
    }

    // =====================================================================
    // 4. PM 분석 View
    // =====================================================================

    @Test
    void PM_분석_View는_이관된_DB에서_설치되고_이관_전_값과_같다() throws IOException {
        Legacy legacy = normalLegacyData();
        // 이관 전 값(옛 테이블에서 직접 계산): 기간 안 시각, 페스티벌 출연 DAY, 동행 관람 DAY
        List<String> showtimesBefore = jdbc.queryForList("SELECT CONCAT_WS('|', st.concert_id, st.show_date, IFNULL(st.start_time, '-')) "
                + "FROM concert_showtimes st JOIN concerts c ON c.id = st.concert_id "
                + "WHERE st.show_date BETWEEN c.start_date AND c.end_date GROUP BY st.concert_id, st.show_date, st.start_time "
                + "ORDER BY 1", String.class);
        List<String> daysBefore = jdbc.queryForList("SELECT CONCAT_WS('|', pd.performance_id, pd.day_no) FROM performance_days pd "
                + "JOIN performances p ON p.id = pd.performance_id JOIN concerts c ON c.id = p.concert_id "
                + "WHERE c.category = 'FESTIVAL' ORDER BY 1", String.class);
        List<String> watchBefore = jdbc.queryForList("SELECT CONCAT_WS('|', id, watch_day) FROM companion_posts ORDER BY id", String.class);
        migrateAll();

        for (String f : List.of("01-schemas-and-definer.sql", "02a-definer-grants.sql", "02-views.sql",
                "03-pm-reader.sql", "03a-pm-reader-grants.sql")) {
            run(renderPm(f));
        }

        // 시각 행이 있던 공연(C1·C3·C5)의 기간 안 값은 같다. C2·C6(KOPIS 보정 대상)은 이관으로 새로 생긴 것
        assertThat(jdbc.queryForList("SELECT CONCAT_WS('|', v.concert_id, v.show_date, IFNULL(v.start_time, '-')) "
                + "FROM loop_analytics.v_concert_showtimes v WHERE v.concert_id IN (?, ?, ?) ORDER BY 1", String.class,
                legacy.c1, legacy.c3, legacy.c5)).isEqualTo(showtimesBefore);
        assertThat(jdbc.queryForList("SELECT CONCAT_WS('|', d.performance_id, d.day_no) FROM loop_analytics.v_performance_days d "
                + "ORDER BY 1", String.class)).isEqualTo(daysBefore);
        assertThat(jdbc.queryForList("SELECT CONCAT_WS('|', cp.id, v.watch_day) FROM loop_analytics_private.pseudo_salt s "
                + "JOIN " + DB + ".companion_posts cp "
                + "JOIN loop_analytics.v_companion_posts v ON v.post_key = LEFT(SHA2(CONCAT(s.salt, ':p:', cp.id), 256), 16) "
                + "WHERE s.id = 1 ORDER BY cp.id", String.class)).isEqualTo(watchBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM loop_analytics.v_concert_schedules", Long.class)).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM loop_analytics.v_performance_schedules", Long.class)).isEqualTo(4);
        // 비교 쿼리(08)도 그대로 돈다
        assertThat(run(renderPm("08-concert-schedules-compare.sql"))).isNotEmpty();

        // 정리 전 권한 회수(07) 뒤에도 View가 동작한다(옛 테이블·watch_day를 읽지 않는다)
        run(renderPm("07-concert-schedules-cleanup.sql"));
        run(SCRIPTS.resolve("90-cleanup.sql"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM loop_analytics.v_companion_posts", Long.class))
                .isEqualTo(legacy.watchDates.size());
        dropPm();
    }

    @Test
    void 되돌릴_때_PM은_96_다음_99_순서로_옛_View와_옛_권한으로_돌아가고_새_권한은_남지_않는다() throws IOException {
        normalLegacyData();
        List<String> showtimesBefore = jdbc.queryForList("SELECT CONCAT_WS('|', concert_id, show_date, IFNULL(start_time, '-')) "
                + "FROM concert_showtimes ORDER BY 1", String.class);
        List<String> daysBefore = jdbc.queryForList("SELECT CONCAT_WS('|', performance_id, day_no) FROM performance_days ORDER BY 1",
                String.class);
        List<String> watchBefore = jdbc.queryForList("SELECT watch_day FROM companion_posts ORDER BY id", String.class);
        migrateAll();
        for (String f : List.of("01-schemas-and-definer.sql", "02a-definer-grants.sql", "02-views.sql",
                "03-pm-reader.sql", "03a-pm-reader-grants.sql")) {
            run(renderPm(f));
        }
        // 이관 뒤 새로 설치한 환경처럼 옛 권한이 없는 상태에서도 96이 되돌릴 수 있어야 한다
        run(renderPm("07-concert-schedules-cleanup.sql"));

        run(renderPm("96-concert-schedules-restore.sql"));
        run(SCRIPTS.resolve("99-rollback-before-open.sql"));

        // 옛 View가 옛 테이블 값 그대로를 보여 준다(옛 테이블은 이관 중 바뀌지 않았다)
        assertThat(jdbc.queryForList("SELECT CONCAT_WS('|', concert_id, show_date, IFNULL(start_time, '-')) "
                + "FROM loop_analytics.v_concert_showtimes ORDER BY 1", String.class)).isEqualTo(showtimesBefore);
        assertThat(jdbc.queryForList("SELECT CONCAT_WS('|', performance_id, day_no) FROM loop_analytics.v_performance_days ORDER BY 1",
                String.class)).isEqualTo(daysBefore);
        assertThat(jdbc.queryForList("SELECT v.watch_day FROM loop_analytics_private.pseudo_salt s JOIN " + DB + ".companion_posts cp "
                + "JOIN loop_analytics.v_companion_posts v ON v.post_key = LEFT(SHA2(CONCAT(s.salt, ':p:', cp.id), 256), 16) "
                + "WHERE s.id = 1 ORDER BY cp.id", String.class)).isEqualTo(watchBefore);
        // 새 View는 없고, 새 테이블·컬럼 권한과 새 View 권한이 남지 않았다
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.views WHERE table_schema = 'loop_analytics' "
                + "AND table_name IN ('v_concert_schedules', 'v_performance_schedules')", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mysql.columns_priv WHERE user = 'analytics_definer' AND db = ? "
                + "AND (table_name IN ('concert_schedules', 'performance_schedules') "
                + "OR (table_name = 'companion_posts' AND column_name = 'schedule_id'))", Long.class, DB)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mysql.tables_priv WHERE user = 'pm_reader' AND db = 'loop_analytics' "
                + "AND table_name IN ('v_concert_schedules', 'v_performance_schedules')", Long.class)).isZero();
        // 96은 다시 실행해도 된다
        run(renderPm("96-concert-schedules-restore.sql"));
        dropPm();
    }

    private Path renderPm(String file) throws IOException {
        String sql = Files.readString(PM_SCRIPTS.resolve(file)).replace("__APP_DB__", DB).replace("__PM_HOST__", "127.0.0.1");
        Path out = Path.of("build/tmp/pm-render").resolve(file);
        Files.createDirectories(out.getParent());
        Files.writeString(out, sql);
        return out;
    }

    private void dropPm() {
        jdbc.execute("DROP DATABASE IF EXISTS loop_analytics");
        jdbc.execute("DROP DATABASE IF EXISTS loop_analytics_private");
        jdbc.execute("DROP USER IF EXISTS 'pm_reader'@'127.0.0.1'");
        jdbc.execute("DROP USER IF EXISTS 'analytics_definer'@'localhost'");
    }

    // =====================================================================
    // 옛 데이터
    // =====================================================================

    /** 정상 옛 데이터(이관 전 운영에서 있을 수 있는 모양들). */
    private record Legacy(long c1, long c2, long c3, long c4, long c5, long c6, long p1, long p2, long p3,
                          Map<Long, LocalDate> watchDates, Map<Long, String> watchDays, long lastPostId) {
    }

    private Legacy normalLegacyData() {
        long u1 = newUser().getId(), u2 = newUser().getId(), u3 = newUser().getId();
        long yuuri = newArtist().getId(), vaundy = newArtist().getId(), ado = newArtist().getId(), aimer = newArtist().getId();
        Map<Long, LocalDate> watchDates = new LinkedHashMap<>();
        Map<Long, String> watchDays = new LinkedHashMap<>();

        // C1 단독 공연 12/5~12/6: 관리자가 정한 시각(12/6 미정), 단독 출연 정보 DAY 1, 동행 DAY1·DAY2
        long c1 = concert("C1 단독", "STAGE", "2026-12-05", "2026-12-06", "토요일(19:00)");
        showtime(c1, "2026-12-05", "18:00:00");
        showtime(c1, "2026-12-06", null);
        long p1 = performance(c1, yuuri, true);
        performanceDay(p1, 1);
        post(watchDates, watchDays, companion(u1, c1, "DAY1"), "2026-12-05", "DAY1");
        post(watchDates, watchDays, companion(u2, c1, "DAY2"), "2026-12-06", "DAY2");

        // C2 시각 행이 없는 공연 11/27(금)~11/29(일): 예전 화면은 KOPIS 안내를 해석해 보여줬다 → 보정 대상
        long c2 = concert("C2 KOPIS", "STAGE", "2026-11-27", "2026-11-29", "토요일(19:00), 일요일(17:00)");

        // C3 페스티벌 11/20~11/22: 시각 일부, 기간 밖 시각 행(R1), 여러 날 출연(1·3), 헤드라이너(2), 동행 DAY3·DAY1
        long c3 = concert("C3 페스티벌", "FESTIVAL", "2026-11-20", "2026-11-22", null);
        showtime(c3, "2026-11-20", "12:00:00");
        showtime(c3, "2026-11-21", "12:00:00");
        showtime(c3, "2026-11-22", null);
        showtime(c3, "2026-11-25", "15:00:00");
        long p2 = performance(c3, vaundy, false);
        performanceDay(p2, 1);
        performanceDay(p2, 3);
        long p3 = performance(c3, ado, true);
        performanceDay(p3, 2);
        post(watchDates, watchDays, companion(u1, c3, "DAY3"), "2026-11-22", "DAY3");
        long last = companion(u3, c3, "DAY1");
        post(watchDates, watchDays, last, "2026-11-20", "DAY1");

        // C4 날짜 미정 공연: 일정 없음
        long c4 = concert("C4 미정", "STAGE", null, null, null);

        // C5 하루 페스티벌 12/24: 같은 시각 행 중복(R3), 출연 DAY 1
        long c5 = concert("C5 하루 페스티벌", "FESTIVAL", "2026-12-24", "2026-12-24", null);
        showtime(c5, "2026-12-24", "17:00:00");
        showtime(c5, "2026-12-24", "17:00:00");
        performanceDay(performance(c5, aimer, false), 1);

        // C6 시각 행도 KOPIS 안내도 없는 공연 1/10: 보정 대상이지만 채울 시각이 없다
        long c6 = concert("C6 안내 없음", "STAGE", "2027-01-10", "2027-01-10", null);

        return new Legacy(c1, c2, c3, c4, c5, c6, p1, p2, p3, watchDates, watchDays, last);
    }

    private static void post(Map<Long, LocalDate> dates, Map<Long, String> days, long id, String date, String day) {
        dates.put(id, LocalDate.parse(date));
        days.put(id, day);
    }

    private User newUser() {
        String name = "u" + (++seq);
        User user = User.builder().authProvider(AuthProvider.KAKAO).providerId("mig-" + name).status(Status.ACTIVE)
                .onboardingCompleted(true).build();
        user.completeOnboarding(name, LocalDate.of(2000, 1, 1), Gender.FEMALE);
        return userRepository.save(user);
    }

    private Artist newArtist() {
        return artistRepository.save(Artist.builder().name("아티스트" + (++seq)).build());
    }

    private long concert(String title, String category, String start, String end, String showtime) {
        return insert("INSERT INTO concerts (title, category, published, companion_status, start_date, end_date, showtime) "
                + "VALUES (?, ?, 1, 'OPEN', ?, ?, ?)", title, category, start, end, showtime);
    }

    private void showtime(long concertId, String date, String time) {
        jdbc.update("INSERT INTO concert_showtimes (concert_id, show_date, start_time) VALUES (?, ?, ?)", concertId, date, time);
    }

    private long performance(long concertId, long artistId, boolean headliner) {
        return insert("INSERT INTO performances (concert_id, artist_id, display_order, headliner, setlist_vote_enabled) "
                + "VALUES (?, ?, ?, ?, 0)", concertId, artistId, ++seq, headliner);
    }

    private void performanceDay(long performanceId, int day) {
        jdbc.update("INSERT INTO performance_days (performance_id, day_no) VALUES (?, ?)", performanceId, day);
    }

    private long companion(long userId, long concertId, String watchDay) {
        return insert("INSERT INTO companion_posts (user_id, concert_id, watch_day, visible, same_gender_only, created_at, updated_at) "
                + "VALUES (?, ?, ?, b'1', b'0', NOW(6), NOW(6))", userId, concertId, watchDay);
    }

    private long insert(String sql, Object... args) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    private List<org.assertj.core.groups.Tuple> times(long concertId) {
        return jdbc.query("SELECT show_date, start_time FROM concert_schedules WHERE concert_id = ? ORDER BY show_date",
                (rs, i) -> tuple(rs.getObject(1, LocalDate.class), rs.getObject(2, LocalTime.class)), concertId);
    }

    private void migrateAll() throws IOException {
        for (String f : List.of("10-schema.sql", "20-data.sql")) run(SCRIPTS.resolve(f));
        assertAllPass(run(SCRIPTS.resolve("30-verify-data.sql")));
        run(SCRIPTS.resolve("40-constraints.sql"));
        assertAllPass(run(SCRIPTS.resolve("50-verify-schema.sql")));
    }

    // =====================================================================
    // 도구
    // =====================================================================

    /** 옛 테이블의 데이터 전체(정렬) - 이관 스크립트가 옛 데이터를 바꾸지 않았는지 본다. */
    private Set<String> legacyDataSnapshot() {
        Set<String> rows = new TreeSet<>();
        rows.addAll(jdbc.queryForList("SELECT CONCAT_WS('|', 'st', concert_id, show_date, IFNULL(start_time, '-')) FROM concert_showtimes", String.class));
        rows.addAll(jdbc.queryForList("SELECT CONCAT_WS('|', 'pd', performance_id, day_no) FROM performance_days", String.class));
        rows.addAll(jdbc.queryForList("SELECT CONCAT_WS('|', 'cp', id, user_id, concert_id, IFNULL(watch_day, '-')) FROM companion_posts", String.class));
        rows.addAll(jdbc.queryForList("SELECT CONCAT_WS('|', 'c', id, IFNULL(start_date, '-'), IFNULL(end_date, '-'), IFNULL(showtime, '-')) FROM concerts", String.class));
        return rows;
    }

    /** DB 구조(컬럼·인덱스·FK)를 정렬된 문자열로. 컬럼 순서·자동 증가 값은 보지 않는다. */
    private Set<String> structure() {
        Set<String> s = new TreeSet<>();
        s.addAll(jdbc.queryForList("SELECT CONCAT_WS('|', 'C', table_name, column_name, column_type, is_nullable, "
                + "IFNULL(column_default, '<none>'), extra) FROM information_schema.columns WHERE table_schema = DATABASE()", String.class));
        s.addAll(jdbc.queryForList("SELECT CONCAT_WS('|', 'I', table_name, index_name, non_unique, "
                + "GROUP_CONCAT(column_name ORDER BY seq_in_index)) FROM information_schema.statistics WHERE table_schema = DATABASE() "
                + "GROUP BY table_name, index_name, non_unique", String.class));
        s.addAll(jdbc.queryForList("SELECT CONCAT_WS('|', 'F', k.table_name, k.constraint_name, "
                + "GROUP_CONCAT(k.column_name ORDER BY k.ordinal_position), k.referenced_table_name, "
                + "GROUP_CONCAT(k.referenced_column_name ORDER BY k.ordinal_position), r.delete_rule, r.update_rule) "
                + "FROM information_schema.key_column_usage k JOIN information_schema.referential_constraints r "
                + "ON r.constraint_schema = k.constraint_schema AND r.constraint_name = k.constraint_name "
                + "WHERE k.table_schema = DATABASE() GROUP BY k.table_name, k.constraint_name, k.referenced_table_name, "
                + "r.delete_rule, r.update_rule", String.class));
        return s;
    }

    /** 정리(90) 전까지 일부러 남기는 옛 구조: 옛 테이블 2개, KOPIS 보정 표시 테이블, watch_day 컬럼·옛 유니크. */
    private static Set<String> withoutLegacyLeftovers(Set<String> structure) {
        Set<String> s = new TreeSet<>();
        for (String line : structure) {
            String[] p = line.split("\\|");
            String table = p[1];
            if (Set.of("concert_showtimes", "performance_days", "mig_kopis_showtime_targets").contains(table)) continue;
            if (table.equals("companion_posts") && p[0].equals("C") && p[2].equals("watch_day")) continue;
            if (table.equals("companion_posts") && p[0].equals("I") && p[2].equals("uq_user_concert_watch_day")) continue;
            s.add(line);
        }
        return s;
    }

    private void truncateAll() {
        jdbc.execute((ConnectionCallback<Void>) con -> {
            try (Statement st = con.createStatement()) {
                List<String> tables = new ArrayList<>();
                try (ResultSet rs = st.executeQuery("SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'")) {
                    while (rs.next()) tables.add(rs.getString(1));
                }
                st.execute("SET FOREIGN_KEY_CHECKS = 0");
                for (String t : tables) st.execute("TRUNCATE TABLE `" + t + "`");
                st.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
            return null;
        });
    }

    /**
     * SQL 파일을 운영에서처럼 한 연결에서 문장 단위로 실행한다(세션 변수·PREPARE가 이어져야 한다).
     * 결과가 있는 문장(SELECT·SHOW)의 행을 모두 모아 돌려준다. 실패한 문장이 있으면 그 자리에서 멈춘다(mysql 클라이언트와 같다).
     */
    private List<Map<String, Object>> run(Path file) throws IOException {
        List<String> statements = split(Files.readString(file));
        return jdbc.execute((ConnectionCallback<List<Map<String, Object>>>) con -> {
            List<Map<String, Object>> rows = new ArrayList<>();
            try (Statement st = con.createStatement()) {
                for (String sql : statements) {
                    try {
                        if (st.execute(sql)) collect(st.getResultSet(), rows);
                    } catch (SQLException e) {
                        throw new SQLException(file.getFileName() + " 실행 실패: " + e.getMessage() + "\n" + sql, e);
                    }
                }
            } finally {
                // 스크립트가 바꾼 세션 상태(USE 다른 DB, sql_mode)가 커넥션 풀의 연결에 남지 않게 되돌린다
                try (Statement reset = con.createStatement()) {
                    reset.execute("USE `" + DB + "`");
                    reset.execute("SET SESSION sql_mode = DEFAULT");
                }
            }
            return rows;
        });
    }

    private static void collect(ResultSet rs, List<Map<String, Object>> rows) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= md.getColumnCount(); i++) row.put(md.getColumnLabel(i), rs.getObject(i));
            rows.add(row);
        }
    }

    /** -- 주석을 빼고 ; 로 나눈다(따옴표 안은 그대로). */
    private static List<String> split(String script) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuote = false;
        char quote = 0;
        for (int i = 0; i < script.length(); i++) {
            char c = script.charAt(i);
            if (!inQuote && c == '-' && i + 1 < script.length() && script.charAt(i + 1) == '-') {
                while (i < script.length() && script.charAt(i) != '\n') i++;
                cur.append('\n');
                continue;
            }
            if (c == '\'' || c == '"' || c == '`') {
                if (!inQuote) { inQuote = true; quote = c; }
                else if (c == quote) {
                    if (i + 1 < script.length() && script.charAt(i + 1) == quote) { cur.append(c).append(c); i++; continue; }
                    inQuote = false;
                }
            }
            if (c == ';' && !inQuote) {
                if (!cur.toString().isBlank()) out.add(cur.toString().trim());
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        if (!cur.toString().isBlank()) out.add(cur.toString().trim());
        return out;
    }

    private static List<Map<String, Object>> severity(List<Map<String, Object>> rows, String severity) {
        return rows.stream().filter(r -> severity.equals(r.get("severity"))).toList();
    }

    private static long cnt(Map<String, Object> row) {
        return ((Number) row.get("cnt")).longValue();
    }

    private static long cntOf(List<Map<String, Object>> rows, String idPrefix) {
        return rows.stream().filter(r -> r.containsKey("cnt") && r.get("check_id") != null
                        && r.get("check_id").toString().startsWith(idPrefix + " "))
                .findFirst().map(ConcertScheduleMigrationMySqlTest::cnt)
                .orElseThrow(() -> new AssertionError(idPrefix + " 결과가 없다: " + rows));
    }

    private static void assertAllPass(List<Map<String, Object>> rows) {
        List<Map<String, Object>> checks = rows.stream().filter(r -> r.containsKey("result")).toList();
        assertThat(checks).isNotEmpty();
        assertThat(checks).allSatisfy(r -> assertThat(r.get("result")).as(String.valueOf(r.get("check_id"))).isEqualTo("PASS"));
    }
}
