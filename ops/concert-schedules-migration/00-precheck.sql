-- =====================================================================
-- 00. 사전 확인 (읽기 전용 - 데이터·스키마를 바꾸지 않는다)
--   실행: 앱 DB를 선택한 상태로  mysql ... <앱 DB> < 00-precheck.sql
--   언제: 이관 전날(미리 파악) + 점검 시작 직후 한 번 더(실제 판단)
--
-- 결과 읽는 법 (check_id / severity / cnt)
--   BLOCK  : 0이 아니면 이관하지 않는다. 데이터를 임의로 고치거나 지우지 않고 보고 → 처리 방식을 정한 뒤 다시 확인
--   REVIEW : 이관은 되지만 옮겨지지 않는 데이터가 있다. 아래 상세 목록을 보고 괜찮은지 확인(예전에도 화면에 안 보이던 데이터)
--   INFO   : 참고 수치(이관 후 40-verify 결과와 비교할 값)
-- =====================================================================

-- ---------------------------------------------------------------------
-- S. 환경·스키마 (결과를 보고서에 붙여 둔다)
-- ---------------------------------------------------------------------
SELECT VERSION() AS mysql_version, @@sql_mode AS sql_mode, @@cte_max_recursion_depth AS cte_max_recursion_depth;

-- 신규 구조가 이미 있으면 이관이 한 번 돌았거나 새 코드가 먼저 떠서 빈 테이블을 만든 것 → README '재실행' 절 확인
SELECT 'S1 이미 있는 신규 구조' AS check_id,
       (SELECT COUNT(*) FROM information_schema.tables
         WHERE table_schema = DATABASE() AND table_name IN ('concert_schedules', 'performance_schedules', 'mig_kopis_showtime_targets')) AS tables_found,
       (SELECT COUNT(*) FROM information_schema.columns
         WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND column_name = 'schedule_id') AS companion_schedule_col;

-- 옛 구조의 실제 정의 - 이관 스크립트는 watch_day 타입을 여기서 읽어 쓴다(ENUM 예상)
SELECT column_name, column_type, is_nullable
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND column_name IN ('watch_day', 'concert_id', 'user_id');
SHOW CREATE TABLE concert_showtimes;
SHOW CREATE TABLE performance_days;
SHOW CREATE TABLE companion_posts;

-- ---------------------------------------------------------------------
-- I. 수치 (이관 후 비교용)
-- ---------------------------------------------------------------------
SELECT 'I1 공연' AS check_id, 'INFO' AS severity, COUNT(*) AS cnt FROM concerts
UNION ALL SELECT 'I2 기간 있는 공연', 'INFO', COUNT(*) FROM concerts WHERE start_date IS NOT NULL AND end_date IS NOT NULL
UNION ALL SELECT 'I3 날짜 미정 공연(둘 다 없음)', 'INFO', COUNT(*) FROM concerts WHERE start_date IS NULL AND end_date IS NULL
UNION ALL SELECT 'I4 만들어질 일정 수(기간의 날짜 합)', 'INFO',
       COALESCE(SUM(DATEDIFF(end_date, start_date) + 1), 0) FROM concerts
       WHERE start_date IS NOT NULL AND end_date IS NOT NULL AND start_date <= end_date
UNION ALL SELECT 'I5 시각 행', 'INFO', COUNT(*) FROM concert_showtimes
UNION ALL SELECT 'I6 시각 행이 없는 기간 공연(KOPIS 시각 보정 대상)', 'INFO', COUNT(*) FROM concerts c
       WHERE c.start_date IS NOT NULL AND c.end_date IS NOT NULL
         AND NOT EXISTS (SELECT 1 FROM concert_showtimes st WHERE st.concert_id = c.id)
UNION ALL SELECT 'I7 그중 KOPIS 시간 안내가 있는 공연', 'INFO', COUNT(*) FROM concerts c
       WHERE c.start_date IS NOT NULL AND c.end_date IS NOT NULL AND c.showtime IS NOT NULL AND c.showtime <> ''
         AND NOT EXISTS (SELECT 1 FROM concert_showtimes st WHERE st.concert_id = c.id)
UNION ALL SELECT 'I8 출연 정보(페스티벌)', 'INFO', COUNT(*) FROM performances p JOIN concerts c ON c.id = p.concert_id WHERE c.category = 'FESTIVAL'
UNION ALL SELECT 'I9 출연 정보(단독 공연 - 일정에 연결하지 않음)', 'INFO', COUNT(*) FROM performances p JOIN concerts c ON c.id = p.concert_id WHERE c.category <> 'FESTIVAL'
UNION ALL SELECT 'I10 출연 DAY 행(페스티벌)', 'INFO', COUNT(*) FROM performance_days pd
       JOIN performances p ON p.id = pd.performance_id JOIN concerts c ON c.id = p.concert_id WHERE c.category = 'FESTIVAL'
UNION ALL SELECT 'I11 동행글', 'INFO', COUNT(*) FROM companion_posts
UNION ALL SELECT 'I12 가장 긴 공연 기간(일)', 'INFO', COALESCE(MAX(DATEDIFF(end_date, start_date) + 1), 0) FROM concerts
       WHERE start_date IS NOT NULL AND end_date IS NOT NULL AND start_date <= end_date;

-- ---------------------------------------------------------------------
-- B. 이관을 막는 데이터 (모두 0이어야 한다)
-- ---------------------------------------------------------------------
SELECT 'B1 시작일만 있거나 종료일만 있는 공연' AS check_id, 'BLOCK' AS severity, COUNT(*) AS cnt
  FROM concerts WHERE (start_date IS NULL) <> (end_date IS NULL)
UNION ALL SELECT 'B2 시작일이 종료일보다 늦은 공연', 'BLOCK', COUNT(*)
  FROM concerts WHERE start_date > end_date
UNION ALL SELECT 'B3 기간이 cte_max_recursion_depth보다 긴 공연', 'BLOCK', COUNT(*)
  FROM concerts WHERE DATEDIFF(end_date, start_date) + 1 > @@cte_max_recursion_depth
UNION ALL SELECT 'B4 같은 날짜에 서로 다른 시각 행(어느 시각을 옮길지 정할 수 없음)', 'BLOCK', COUNT(*)
  FROM (SELECT concert_id, show_date FROM concert_showtimes GROUP BY concert_id, show_date
        HAVING COUNT(DISTINCT IFNULL(CAST(start_time AS CHAR), '<null>')) > 1) x
UNION ALL SELECT 'B5 페스티벌 출연 DAY가 기간 밖이거나 기간 없는 페스티벌의 출연 DAY', 'BLOCK', COUNT(*)
  FROM performance_days pd JOIN performances p ON p.id = pd.performance_id JOIN concerts c ON c.id = p.concert_id
  WHERE c.category = 'FESTIVAL'
    AND (c.start_date IS NULL OR c.end_date IS NULL OR pd.day_no < 1 OR pd.day_no > DATEDIFF(c.end_date, c.start_date) + 1)
UNION ALL SELECT 'B6 관람일을 일정에 연결할 수 없는 동행글(날짜 미정·기간 밖 DAY·값 오류)', 'BLOCK', COUNT(*)
  FROM companion_posts cp JOIN concerts c ON c.id = cp.concert_id
  WHERE c.start_date IS NULL OR c.end_date IS NULL
     OR cp.watch_day NOT IN ('DAY1', 'DAY2', 'DAY3', 'DAY4')
     OR CAST(SUBSTRING(cp.watch_day, 4) AS UNSIGNED) > DATEDIFF(c.end_date, c.start_date) + 1;

-- B 상세 (0건이 아닐 때 보고서에 붙인다)
SELECT 'B1' AS check_id, id AS concert_id, title, category, start_date, end_date, published
  FROM concerts WHERE (start_date IS NULL) <> (end_date IS NULL) ORDER BY id LIMIT 100;
SELECT 'B2' AS check_id, id AS concert_id, title, start_date, end_date FROM concerts WHERE start_date > end_date ORDER BY id LIMIT 100;
SELECT 'B4' AS check_id, st.concert_id, st.show_date, GROUP_CONCAT(IFNULL(CAST(st.start_time AS CHAR), 'NULL')) AS times
  FROM concert_showtimes st GROUP BY st.concert_id, st.show_date
  HAVING COUNT(DISTINCT IFNULL(CAST(st.start_time AS CHAR), '<null>')) > 1 ORDER BY st.concert_id LIMIT 100;
SELECT 'B5' AS check_id, c.id AS concert_id, c.title, c.start_date, c.end_date, p.id AS performance_id, pd.day_no
  FROM performance_days pd JOIN performances p ON p.id = pd.performance_id JOIN concerts c ON c.id = p.concert_id
  WHERE c.category = 'FESTIVAL'
    AND (c.start_date IS NULL OR c.end_date IS NULL OR pd.day_no < 1 OR pd.day_no > DATEDIFF(c.end_date, c.start_date) + 1)
  ORDER BY c.id LIMIT 100;
SELECT 'B6' AS check_id, cp.id AS companion_post_id, c.id AS concert_id, c.title, c.start_date, c.end_date, cp.watch_day,
       cp.created_at
  FROM companion_posts cp JOIN concerts c ON c.id = cp.concert_id
  WHERE c.start_date IS NULL OR c.end_date IS NULL
     OR cp.watch_day NOT IN ('DAY1', 'DAY2', 'DAY3', 'DAY4')
     OR CAST(SUBSTRING(cp.watch_day, 4) AS UNSIGNED) > DATEDIFF(c.end_date, c.start_date) + 1
  ORDER BY c.id, cp.id LIMIT 100;

-- ---------------------------------------------------------------------
-- R. 옮겨지지 않는 데이터 (이관은 가능 - 예전에도 화면에 나오지 않던 값인지 확인)
--   옛 테이블은 정리 단계(90) 전까지 그대로 남는다 - 지우지 않는다
-- ---------------------------------------------------------------------
SELECT 'R1 기간 밖 날짜의 시각 행(예전 화면에도 안 보임 → 옮기지 않음)' AS check_id, 'REVIEW' AS severity, COUNT(*) AS cnt
  FROM concert_showtimes st JOIN concerts c ON c.id = st.concert_id
  WHERE c.start_date IS NOT NULL AND c.end_date IS NOT NULL AND (st.show_date < c.start_date OR st.show_date > c.end_date)
UNION ALL SELECT 'R2 날짜 미정 공연의 시각 행(옮기지 않음)', 'REVIEW', COUNT(*)
  FROM concert_showtimes st JOIN concerts c ON c.id = st.concert_id WHERE c.start_date IS NULL OR c.end_date IS NULL
UNION ALL SELECT 'R3 완전히 같은 시각 행 중복(하나로 합쳐짐)', 'REVIEW', COALESCE(SUM(n - 1), 0)
  FROM (SELECT COUNT(*) AS n FROM concert_showtimes GROUP BY concert_id, show_date HAVING COUNT(*) > 1
          AND COUNT(DISTINCT IFNULL(CAST(start_time AS CHAR), '<null>')) = 1) x
UNION ALL SELECT 'R4 단독 공연 출연 정보의 DAY 행(정책상 일정에 연결하지 않음)', 'REVIEW', COUNT(*)
  FROM performance_days pd JOIN performances p ON p.id = pd.performance_id JOIN concerts c ON c.id = p.concert_id
  WHERE c.category <> 'FESTIVAL'
UNION ALL SELECT 'R5 출연 DAY가 하나도 없는 페스티벌 라인업(출연일 없이 남음)', 'REVIEW', COUNT(*)
  FROM performances p JOIN concerts c ON c.id = p.concert_id
  WHERE c.category = 'FESTIVAL' AND NOT EXISTS (SELECT 1 FROM performance_days pd WHERE pd.performance_id = p.id);

SELECT 'R1' AS check_id, c.id AS concert_id, c.title, c.start_date, c.end_date, st.show_date, st.start_time
  FROM concert_showtimes st JOIN concerts c ON c.id = st.concert_id
  WHERE c.start_date IS NOT NULL AND c.end_date IS NOT NULL AND (st.show_date < c.start_date OR st.show_date > c.end_date)
  ORDER BY c.id LIMIT 100;
SELECT 'R2' AS check_id, c.id AS concert_id, c.title, st.show_date, st.start_time
  FROM concert_showtimes st JOIN concerts c ON c.id = st.concert_id WHERE c.start_date IS NULL OR c.end_date IS NULL
  ORDER BY c.id LIMIT 100;
SELECT 'R5' AS check_id, c.id AS concert_id, c.title, p.id AS performance_id
  FROM performances p JOIN concerts c ON c.id = p.concert_id
  WHERE c.category = 'FESTIVAL' AND NOT EXISTS (SELECT 1 FROM performance_days pd WHERE pd.performance_id = p.id)
  ORDER BY c.id LIMIT 100;
