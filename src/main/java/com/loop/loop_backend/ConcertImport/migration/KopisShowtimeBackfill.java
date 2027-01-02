package com.loop.loop_backend.ConcertImport.migration;

import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.ConcertImport.kopis.KopisShowtimes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 일회성 데이터 이관(공연 일정 구조 변경, STEP 7): 예전 공연의 KOPIS 공연 시각을 공연 일정에 채운다.
 *
 * 예전에는 시각 행(concert_showtimes)이 하나도 없는 공연이면 상세 화면이 KOPIS 공연 시간 안내(concerts.showtime)를
 * 그때그때 해석해 보여줬다. 이제 그 해석을 하지 않으므로(ConcertShowtimeDto), 보이던 시각이 사라지지 않게 이관 때 한 번 채운다.
 *
 * - 대상: 이관 SQL(20-data.sql)이 mig_kopis_showtime_targets에 표시한 공연만 = 이관 전 시각 행이 하나도 없던 공연.
 *   시각 행이 있던 공연(관리자가 정한 시각)은 대상이 아니다.
 * - 채우는 값: KopisShowtimes.schedules - 예전 실시간 해석과 같은 규칙.
 * - 덮어쓰지 않는다: 시각이 비어 있는(start_time IS NULL) 일정만 바꾼다.
 * - 다시 실행해도 된다: 공연마다 한 트랜잭션으로 채우고 처리 시각(filled_at)을 남긴다. 처리한 공연은 다시 보지 않고,
 *   중간에 실패하면 남은 공연만 다음 실행에서 처리한다. 표시는 지우지 않는다 - 검증(60-verify-kopis.sql)에서 대상을 확인한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KopisShowtimeBackfill {

    static final String TARGET_TABLE = "mig_kopis_showtime_targets";

    private final JdbcTemplate jdbcTemplate;
    private final PlatformTransactionManager transactionManager;

    public record Result(int concerts, int filledSchedules) {
    }

    public Result run() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        List<Long> targets = jdbcTemplate.queryForList(
                "SELECT concert_id FROM " + TARGET_TABLE + " WHERE filled_at IS NULL ORDER BY concert_id", Long.class);
        int filled = 0;
        for (Long concertId : targets) {
            Integer count = tx.execute(status -> fill(concertId));
            filled += count == null ? 0 : count;
        }
        log.info("KOPIS 공연 시각 보정: 공연 {}건, 시각을 채운 일정 {}건", targets.size(), filled);
        return new Result(targets.size(), filled);
    }

    private int fill(Long concertId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT showtime, start_date, end_date FROM concerts WHERE id = ?", concertId);
        int filled = 0;
        if (!rows.isEmpty()) {
            Map<String, Object> concert = rows.get(0);
            List<ConcertSchedule.Slot> slots = KopisShowtimes.schedules(
                    (String) concert.get("showtime"), toLocalDate(concert.get("start_date")), toLocalDate(concert.get("end_date")));
            for (ConcertSchedule.Slot slot : slots) {
                if (slot.startTime() == null) continue;
                filled += jdbcTemplate.update(
                        "UPDATE concert_schedules SET start_time = ? WHERE concert_id = ? AND show_date = ? AND start_time IS NULL",
                        slot.startTime(), concertId, Date.valueOf(slot.date()));
            }
        }
        jdbcTemplate.update("UPDATE " + TARGET_TABLE + " SET filled_at = NOW() WHERE concert_id = ?", concertId);
        return filled;
    }

    private static LocalDate toLocalDate(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate date) return date;
        return ((Date) value).toLocalDate();
    }
}
