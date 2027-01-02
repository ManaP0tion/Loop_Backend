-- =====================================================================
-- 95b. 서비스를 연 뒤 구버전으로 돌아갈 때 - [옮기기]   (README 롤백 L2)
--   95a가 모두 PASS일 때만. 새 코드가 쓴 데이터를 구버전이 읽는 옛 테이블에 옮긴다(한 트랜잭션).
--   이어서 99-rollback-before-open.sql을 실행하고 구버전을 배포한다.
--   옛 테이블에서 지금 일정 기간 밖의 행(예전에도 화면에 안 보이던 행)은 지우지 않는다.
-- =====================================================================

START TRANSACTION;

-- 시각: 구버전이 읽는 concert_showtimes를 지금 일정으로 맞춘다(관리자가 바꾼 시각·KOPIS 보정 시각 포함).
-- 지금 기간 안의 옛 행만 지우고 일정으로 다시 넣는다
DELETE st FROM concert_showtimes st JOIN concerts c ON c.id = st.concert_id
 WHERE st.show_date BETWEEN c.start_date AND c.end_date;
INSERT INTO concert_showtimes (concert_id, show_date, start_time)
SELECT concert_id, show_date, start_time FROM concert_schedules;

-- 라인업: 페스티벌 출연 DAY를 지금 출연 일정으로 맞춘다
DELETE pd FROM performance_days pd
  JOIN performances p ON p.id = pd.performance_id JOIN concerts c ON c.id = p.concert_id
 WHERE c.category = 'FESTIVAL';
INSERT INTO performance_days (performance_id, day_no)
SELECT ps.performance_id, DATEDIFF(cs.show_date, c.start_date) + 1
  FROM performance_schedules ps JOIN concert_schedules cs ON cs.id = ps.schedule_id JOIN concerts c ON c.id = cs.concert_id;
-- 구버전의 단독 공연 출연 정보는 DAY 1 행이 있어야 한다(새 코드가 만든 출연 정보에는 없다)
INSERT INTO performance_days (performance_id, day_no)
SELECT p.id, 1 FROM performances p JOIN concerts c ON c.id = p.concert_id
 WHERE c.category <> 'FESTIVAL' AND NOT EXISTS (SELECT 1 FROM performance_days pd WHERE pd.performance_id = p.id);
-- 구버전 페스티벌 라인업은 출연 DAY가 비어 있을 수 없다 - 출연 일정이 없는 라인업이 있으면 여기서 0이 아니다(보고 후 판단)
SELECT 'RS4 출연 DAY가 없는 페스티벌 라인업' AS check_id, COUNT(*) AS cnt FROM performances p JOIN concerts c ON c.id = p.concert_id
 WHERE c.category = 'FESTIVAL' AND NOT EXISTS (SELECT 1 FROM performance_days pd WHERE pd.performance_id = p.id);

-- 동행글: 새 코드가 만든 글(watch_day 비어 있음)에 DAY를 채운다
UPDATE companion_posts cp
  JOIN concert_schedules cs ON cs.id = cp.schedule_id JOIN concerts c ON c.id = cp.concert_id
   SET cp.watch_day = CONCAT('DAY', DATEDIFF(cs.show_date, c.start_date) + 1)
 WHERE cp.watch_day IS NULL;

COMMIT;

-- 05로 이관 전에 고친 날짜가 있어도 되돌리지 않는다: 서비스를 연 뒤 관리자가 그 공연을 정상으로 고쳤을 수 있다.
-- 표를 지워 이어서 실행하는 99가 복원하지 않게 한다(지우기 전 내용은 보고서에 남긴다)
SET @s = IF(EXISTS (SELECT 1 FROM information_schema.tables
                     WHERE table_schema = DATABASE() AND table_name = 'mig_concert_dates_backup'),
            'SELECT b.*, c.start_date AS now_start, c.end_date AS now_end FROM mig_concert_dates_backup b JOIN concerts c ON c.id = b.concert_id',
            'DO 0');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;
DROP TABLE IF EXISTS mig_concert_dates_backup;
