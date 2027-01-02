-- =====================================================================
-- 60. KOPIS 공연 시각 보정 검증 (읽기 전용) - 일회성 Java 작업(README 6단계) 다음
--   판정: 첫 번째 결과가 모두 PASS. 두 번째 결과(채운 수)를 보고서에 남긴다.
--   보정은 예전 화면의 KOPIS 실시간 해석과 같은 규칙이다(KopisShowtimes) - 해석이 맞는지는 Java 테스트가 본다
--   (KopisShowtimesTest, ConcertScheduleMigrationMySqlTest).
-- =====================================================================

SELECT check_id, cnt, IF(cnt = 0, 'PASS', 'FAIL') AS result FROM (
  SELECT 'K1 아직 처리되지 않은 보정 대상(0이 아니면 Java 작업을 다시 실행)' AS check_id,
         COUNT(*) AS cnt FROM mig_kopis_showtime_targets WHERE filled_at IS NULL
  UNION ALL
  -- 보정 대상이 아닌 공연(시각 행이 있던 공연)의 시각은 그대로다: 기간 안 시각 행과 같고, 없던 시각이 생기지 않았다
  SELECT 'K2 보정 대상이 아닌 공연의 시각이 옛 시각 행과 다름', COUNT(*) FROM concert_showtimes st
   JOIN concerts c ON c.id = st.concert_id
   LEFT JOIN concert_schedules cs ON cs.concert_id = st.concert_id AND cs.show_date = st.show_date
   WHERE st.show_date BETWEEN c.start_date AND c.end_date AND (cs.id IS NULL OR NOT (cs.start_time <=> st.start_time))
  UNION ALL
  SELECT 'K3 보정 대상이 아닌데 시각 행 없이 시각이 생긴 일정', COUNT(*) FROM concert_schedules cs
   WHERE cs.start_time IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM mig_kopis_showtime_targets t WHERE t.concert_id = cs.concert_id)
     AND NOT EXISTS (SELECT 1 FROM concert_showtimes st WHERE st.concert_id = cs.concert_id AND st.show_date = cs.show_date)
) checks;

SELECT 'K4 보정 대상 공연' AS item, COUNT(*) AS cnt FROM mig_kopis_showtime_targets
UNION ALL SELECT 'K5 시각이 채워진 일정(보정 대상 공연)', COUNT(*) FROM concert_schedules cs
  JOIN mig_kopis_showtime_targets t ON t.concert_id = cs.concert_id WHERE cs.start_time IS NOT NULL
UNION ALL SELECT 'K6 시각이 미정으로 남은 일정(보정 대상 공연 - KOPIS 안내로 정할 수 없는 날)', COUNT(*) FROM concert_schedules cs
  JOIN mig_kopis_showtime_targets t ON t.concert_id = cs.concert_id WHERE cs.start_time IS NULL;
