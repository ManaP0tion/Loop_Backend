-- =====================================================================
-- 30. 데이터 검증 (읽기 전용) - 제약을 걸기(40) 전에 반드시 통과해야 한다
--   실행: 20-data.sql 다음
--   판정: 아래 첫 번째 결과의 모든 행이 cnt = 0 이어야 한다(PASS). 하나라도 0이 아니면 40으로 가지 않고
--         99-rollback-before-open.sql로 되돌린다. 상세 목록을 보고서에 붙인다.
--   두 번째 결과(INFO)는 00-precheck의 I 수치와 같아야 한다.
-- =====================================================================

SELECT check_id, cnt, IF(cnt = 0, 'PASS', 'FAIL') AS result FROM (
  -- 날짜 보존: 기간이 있는 공연은 시작일~종료일의 날짜 수만큼 일정이 있고, 첫날·마지막 날이 시작일·종료일이다
  SELECT 'V1 일정 수가 기간 일수와 다른 공연' AS check_id, COUNT(*) AS cnt FROM concerts c
   WHERE c.start_date IS NOT NULL AND c.end_date IS NOT NULL
     AND (SELECT COUNT(*) FROM concert_schedules cs WHERE cs.concert_id = c.id) <> DATEDIFF(c.end_date, c.start_date) + 1
  UNION ALL
  SELECT 'V2 일정의 첫날·마지막 날이 시작일·종료일과 다른 공연', COUNT(*) FROM concerts c
   JOIN (SELECT concert_id, MIN(show_date) AS first_day, MAX(show_date) AS last_day FROM concert_schedules GROUP BY concert_id) s
     ON s.concert_id = c.id
   WHERE NOT (s.first_day <=> c.start_date AND s.last_day <=> c.end_date)
  UNION ALL
  SELECT 'V3 날짜 미정 공연에 생긴 일정', COUNT(*) FROM concert_schedules cs JOIN concerts c ON c.id = cs.concert_id
   WHERE c.start_date IS NULL OR c.end_date IS NULL
  UNION ALL
  -- 시각 보존: 기간 안의 시각 행은 모두 같은 날짜의 일정에 같은 시각으로 있다(미정은 NULL 그대로)
  SELECT 'V4 기간 안 시각 행과 시각이 다른 일정', COUNT(*) FROM concert_showtimes st
   JOIN concerts c ON c.id = st.concert_id
   LEFT JOIN concert_schedules cs ON cs.concert_id = st.concert_id AND cs.show_date = st.show_date
   WHERE st.show_date BETWEEN c.start_date AND c.end_date
     AND (cs.id IS NULL OR NOT (cs.start_time <=> st.start_time))
  UNION ALL
  -- 없던 시각이 생기지 않았다(KOPIS 보정 전이라 시각 행이 없던 날은 모두 NULL)
  SELECT 'V5 시각 행이 없던 날인데 시각이 있는 일정', COUNT(*) FROM concert_schedules cs
   WHERE cs.start_time IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM concert_showtimes st WHERE st.concert_id = cs.concert_id AND st.show_date = cs.show_date)
  UNION ALL
  -- 라인업 출연일 보존: 옛 DAY를 날짜로 바꾼 것과 새 출연 일정의 날짜가 양쪽으로 같다(페스티벌)
  SELECT 'V6 옛 출연 DAY 중 새 출연 일정에 없는 것', COUNT(*) FROM performance_days pd
   JOIN performances p ON p.id = pd.performance_id JOIN concerts c ON c.id = p.concert_id
   WHERE c.category = 'FESTIVAL' AND NOT EXISTS (
     SELECT 1 FROM performance_schedules ps JOIN concert_schedules cs ON cs.id = ps.schedule_id
      WHERE ps.performance_id = pd.performance_id AND cs.show_date = c.start_date + INTERVAL (pd.day_no - 1) DAY)
  UNION ALL
  SELECT 'V7 새 출연 일정 중 옛 출연 DAY에 없는 것', COUNT(*) FROM performance_schedules ps
   JOIN concert_schedules cs ON cs.id = ps.schedule_id JOIN performances p ON p.id = ps.performance_id
   JOIN concerts c ON c.id = p.concert_id
   WHERE NOT EXISTS (SELECT 1 FROM performance_days pd
                      WHERE pd.performance_id = ps.performance_id AND pd.day_no = DATEDIFF(cs.show_date, c.start_date) + 1)
  UNION ALL
  SELECT 'V8 출연 일정이 다른 공연의 일정을 가리킴', COUNT(*) FROM performance_schedules ps
   JOIN concert_schedules cs ON cs.id = ps.schedule_id JOIN performances p ON p.id = ps.performance_id
   WHERE cs.concert_id <> p.concert_id
  UNION ALL
  -- 단독 공연 출연 정보는 일정에 연결하지 않는다
  SELECT 'V9 단독 공연 출연 정보의 출연 일정', COUNT(*) FROM performance_schedules ps
   JOIN performances p ON p.id = ps.performance_id JOIN concerts c ON c.id = p.concert_id
   WHERE c.category <> 'FESTIVAL'
  UNION ALL
  -- 동행글 관람일 보존: 모든 글이 같은 공연의 일정에 연결되고, 그 날짜가 옛 DAY의 날짜와 같다
  SELECT 'V10 관람일(schedule_id)이 비어 있는 동행글 - 0이어야 40에서 NOT NULL을 걸 수 있다', COUNT(*)
   FROM companion_posts WHERE schedule_id IS NULL
  UNION ALL
  SELECT 'V11 관람일 날짜가 옛 DAY와 다르거나 다른 공연의 일정', COUNT(*) FROM companion_posts cp
   JOIN concerts c ON c.id = cp.concert_id JOIN concert_schedules cs ON cs.id = cp.schedule_id
   WHERE cs.concert_id <> cp.concert_id
      OR cs.show_date <> c.start_date + INTERVAL (CAST(SUBSTRING(cp.watch_day, 4) AS UNSIGNED) - 1) DAY
  UNION ALL
  SELECT 'V12 같은 사람·같은 관람일 동행글 중복(새 유니크 제약 위반 예정)', COUNT(*) FROM (
     SELECT user_id, schedule_id FROM companion_posts WHERE schedule_id IS NOT NULL
      GROUP BY user_id, schedule_id HAVING COUNT(*) > 1) x
  UNION ALL
  -- KOPIS 보정 대상은 시각 행이 없던 기간 공연과 정확히 같다
  SELECT 'V13 KOPIS 보정 대상이 00-precheck I6과 다름', ABS(
     (SELECT COUNT(*) FROM mig_kopis_showtime_targets WHERE filled_at IS NULL)
   - (SELECT COUNT(*) FROM concerts c WHERE c.start_date IS NOT NULL AND c.end_date IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM concert_showtimes st WHERE st.concert_id = c.id)))
) checks;

-- INFO: 00-precheck와 비교(같아야 한다)
SELECT 'I4 일정 수' AS check_id, (SELECT COUNT(*) FROM concert_schedules) AS cnt
UNION ALL SELECT 'I6 KOPIS 보정 대상', (SELECT COUNT(*) FROM mig_kopis_showtime_targets)
UNION ALL SELECT 'I10 출연 일정 연결(페스티벌 출연 DAY 행과 같음)', (SELECT COUNT(*) FROM performance_schedules)
UNION ALL SELECT 'I11 동행글', (SELECT COUNT(*) FROM companion_posts);

-- FAIL일 때 상세
SELECT 'V10' AS check_id, cp.id AS companion_post_id, cp.concert_id, cp.watch_day
  FROM companion_posts cp WHERE cp.schedule_id IS NULL ORDER BY cp.id LIMIT 100;
