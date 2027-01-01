-- =====================================================================
-- 95a. 서비스를 연 뒤 구버전으로 돌아갈 때 - [확인] (읽기 전용)   (README 롤백 L2)
--   순서: 앱 멈춤 → 백업 → 95a(확인) → 모두 PASS면 95b(옮기기) → 99-rollback-before-open.sql → 구버전 배포
--   FAIL이 있으면 옛 구조로 표현할 수 없는 데이터가 생긴 것이다(비연속 공연, DAY5 이상 동행글 등).
--   95b로 가지 않는다 → 그 데이터를 어떻게 할지 정하거나, 이관 직전 백업으로 복구(이관 뒤 쓰기는 잃는다)
--   정리(90)를 실행한 뒤에는 옛 테이블이 없어 쓸 수 없다.
-- =====================================================================

SELECT check_id, cnt, IF(cnt = 0, 'PASS', 'FAIL') AS result FROM (
  SELECT 'RS1 일정이 이어지지 않는 공연(구버전은 시작일~종료일 매일을 공연일로 본다)' AS check_id, COUNT(*) AS cnt
    FROM concerts c
   WHERE c.start_date IS NOT NULL
     AND (SELECT COUNT(*) FROM concert_schedules cs WHERE cs.concert_id = c.id) <> DATEDIFF(c.end_date, c.start_date) + 1
  UNION ALL
  SELECT 'RS2 관람일이 DAY5 이상인 동행글(구버전 watch_day는 DAY1~DAY4)', COUNT(*)
    FROM companion_posts cp JOIN concert_schedules cs ON cs.id = cp.schedule_id JOIN concerts c ON c.id = cp.concert_id
   WHERE DATEDIFF(cs.show_date, c.start_date) + 1 > 4
  UNION ALL
  SELECT 'RS3 옛 DAY와 관람일이 어긋난 기존 동행글', COUNT(*)
    FROM companion_posts cp JOIN concert_schedules cs ON cs.id = cp.schedule_id JOIN concerts c ON c.id = cp.concert_id
   WHERE cp.watch_day IS NOT NULL
     AND CAST(SUBSTRING(cp.watch_day, 4) AS UNSIGNED) <> DATEDIFF(cs.show_date, c.start_date) + 1
) checks;
