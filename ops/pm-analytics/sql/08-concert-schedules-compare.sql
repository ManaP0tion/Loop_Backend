-- =====================================================================
-- 08. 공연 일정 구조 변경 - 이관 전후 분석 결과 비교 (읽기 전용, root 또는 pm_reader)
--   언제: [전] 이관 시작 직전(옛 View)  [후] 앱 DB 이관(40)·PM View 갱신(02a→02→03a)·KOPIS 보정 다음
--   방법: 같은 쿼리를 전·후에 실행해 결과를 파일로 남기고(mysql -B ... > before.tsv / after.tsv) diff 한다.
--         행마다 건수와 지문(checksum)만 나온다 - 개인정보 없음.
--
-- 같아야 하는 것 / 달라도 되는 것(이관 설계상 정해진 차이)
--   [A] v_concert_showtimes  : 전에 있던 공연은 같아야 한다. 단, 전 결과의 기간 밖·날짜 미정 시각 행(앱 00-precheck R1·R2)은 후에 없다.
--                              후에만 있는 공연 = 시각 행이 없던 공연(KOPIS 보정 대상, 앱 00-precheck I6) - 일정이 생기고 KOPIS 시각이 채워진다.
--   [B] v_performance_days   : 페스티벌 라인업은 같아야 한다. 단독 공연 출연 정보(전에는 DAY 1 행)는 후에 없다(정책).
--   [C] v_companion_posts    : 모든 글의 watch_day가 같아야 한다(후에는 schedule_id·watch_date가 더 있다).
-- =====================================================================

-- [A] 공연별 시각 (concert_id, 행 수, 지문)
SELECT v.concert_id, COUNT(*) AS rows_cnt,
       BIT_XOR(CRC32(CONCAT_WS('|', v.show_date, IFNULL(CAST(v.start_time AS CHAR), '-')))) AS fingerprint
FROM loop_analytics.v_concert_showtimes v
JOIN loop_analytics.v_concerts c ON c.concert_id = v.concert_id
WHERE v.show_date BETWEEN c.start_date AND c.end_date     -- 기간 안만(기간 밖 행은 설계상 옮기지 않는다)
GROUP BY v.concert_id
ORDER BY v.concert_id;

-- [B] 페스티벌 출연 정보별 출연 DAY
SELECT d.performance_id, COUNT(*) AS days_cnt, BIT_XOR(CRC32(d.day_no)) AS fingerprint
FROM loop_analytics.v_performance_days d
JOIN loop_analytics.v_performances p ON p.performance_id = d.performance_id
JOIN loop_analytics.v_concerts c ON c.concert_id = p.concert_id
WHERE c.category = 'FESTIVAL'
GROUP BY d.performance_id
ORDER BY d.performance_id;

-- [C] 동행글 관람 DAY (전체 건수 + 지문 한 줄)
SELECT COUNT(*) AS posts_cnt, BIT_XOR(CRC32(CONCAT_WS('|', post_key, watch_day))) AS fingerprint
FROM loop_analytics.v_companion_posts;
