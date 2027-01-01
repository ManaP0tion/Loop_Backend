-- =====================================================================
-- 99. 되돌리기 - 서비스를 다시 열기 전(신규 코드로 사용자·관리자 쓰기가 없었을 때)에만
--   언제: 10~50 어디서든 실패했을 때, 또는 새 코드 점검 중 문제가 있어 구버전으로 돌아갈 때(README 롤백 L0·L1)
--   하는 일: 신규 구조를 지우고 companion_posts를 옛 모양으로 되돌린다. 05로 고친 날짜가 있으면 고치기 전 값으로 되돌린다.
--            옛 테이블·컬럼은 처음부터 건드리지 않았으므로
--            데이터 손실이 없다. KOPIS 보정 결과(신규 테이블에만 있음)도 함께 사라진다 - 다시 이관하면 다시 채운다.
--   여러 번 실행해도 된다(있는 것만 지운다). 실행 뒤 구버전 코드를 띄운다.
--   주의: 서비스를 연 뒤(새 코드로 동행글 등이 쓰인 뒤)에는 이 스크립트만으로 되돌리지 않는다 → 95a-reverse-sync-check.sql
--   주의: 정리(90-cleanup) 뒤에는 쓸 수 없다 - 옛 테이블·watch_day·옛 유니크가 없다(옛 유니크가 user_id FK를 받쳐야
--         새 유니크를 지울 수 있다). 그때는 백업 복구뿐이다.
-- =====================================================================

-- companion_posts: FK → 유니크 → 컬럼 순서로(있을 때만)
SET @s = IF(EXISTS (SELECT 1 FROM information_schema.referential_constraints
                     WHERE constraint_schema = DATABASE() AND constraint_name = 'fk_companion_post_schedule'),
            'ALTER TABLE companion_posts DROP FOREIGN KEY fk_companion_post_schedule', 'DO 0');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @s = IF(EXISTS (SELECT 1 FROM information_schema.statistics
                     WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND index_name = 'uq_companion_user_schedule'),
            'ALTER TABLE companion_posts DROP INDEX uq_companion_user_schedule', 'DO 0');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- FK를 지우면 MySQL이 만들어 둔 같은 이름의 인덱스가 남을 수 있다
SET @s = IF(EXISTS (SELECT 1 FROM information_schema.statistics
                     WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND index_name = 'fk_companion_post_schedule'),
            'ALTER TABLE companion_posts DROP INDEX fk_companion_post_schedule', 'DO 0');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @s = IF(EXISTS (SELECT 1 FROM information_schema.columns
                     WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND column_name = 'schedule_id'),
            'ALTER TABLE companion_posts DROP COLUMN schedule_id', 'DO 0');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- watch_day를 다시 NOT NULL로(타입은 그대로). 비어 있는 행이 있으면 여기서 멈춘다 → 95a·95b(reverse-sync)가 먼저다
SET SESSION sql_mode = CONCAT_WS(',', @@SESSION.sql_mode, 'STRICT_ALL_TABLES');
-- (SELECT ... INTO는 행이 없으면 변수를 바꾸지 않는다 - 직전 값이 다시 실행되지 않게 먼저 비운다)
SET @s = NULL;
SELECT CONCAT('ALTER TABLE companion_posts MODIFY watch_day ', column_type, ' NOT NULL') INTO @s
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND column_name = 'watch_day';
SET @s = IFNULL(@s, 'DO 0');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;

DROP TABLE IF EXISTS performance_schedules;
DROP TABLE IF EXISTS mig_kopis_showtime_targets;
DROP TABLE IF EXISTS concert_schedules;

-- 05로 이관 전에 날짜를 고쳤다면 고치기 전 값으로 되돌린다(고친 적이 없으면 표가 없어 넘어간다)
SET @s = IF(EXISTS (SELECT 1 FROM information_schema.tables
                     WHERE table_schema = DATABASE() AND table_name = 'mig_concert_dates_backup'),
            'UPDATE concerts c JOIN mig_concert_dates_backup b ON b.concert_id = c.id SET c.start_date = b.start_date, c.end_date = b.end_date',
            'DO 0');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;
DROP TABLE IF EXISTS mig_concert_dates_backup;
