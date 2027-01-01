-- =====================================================================
-- 40. 제약 걸기 - 30-verify-data.sql이 모두 PASS일 때만
--   실행: 30 다음. 앱은 멈춘 상태
--   - companion_posts.schedule_id: NOT NULL + FK(RESTRICT) + 유니크(user_id, schedule_id)
--   - companion_posts.watch_day: NULL 허용으로 바꾼다(새 코드는 이 컬럼을 쓰지 않는다). 타입은 실제 DB에서 읽어 그대로 둔다
--   - 옛 유니크(user_id, concert_id, watch_day)와 옛 테이블은 정리(90)까지 남긴다 - 구버전으로 되돌릴 때 필요
--   실패하면: 그 문장 이후는 적용되지 않는다. 99-rollback-before-open.sql로 되돌리고 원인을 확인한다
--     (예: 'Invalid use of NULL value' = schedule_id가 빈 글이 있다 → 30-verify의 V10을 다시 본다)
-- =====================================================================

-- 엄격 모드로 실행한다 - 비엄격 모드면 NULL이 0으로 바뀌어 NOT NULL 변경이 조용히 통과할 수 있다
SET SESSION sql_mode = CONCAT_WS(',', @@SESSION.sql_mode, 'STRICT_ALL_TABLES');

ALTER TABLE companion_posts MODIFY schedule_id bigint NOT NULL;

ALTER TABLE companion_posts
  ADD CONSTRAINT fk_companion_post_schedule FOREIGN KEY (schedule_id) REFERENCES concert_schedules (id),
  ADD UNIQUE KEY uq_companion_user_schedule (user_id, schedule_id);

-- watch_day를 NULL 허용으로(타입은 그대로 - 보통 enum('DAY1','DAY2','DAY3','DAY4'))
SET @ddl = NULL;  -- SELECT ... INTO는 행이 없으면 변수를 바꾸지 않는다
SELECT CONCAT('ALTER TABLE companion_posts MODIFY watch_day ', column_type, ' NULL') INTO @ddl
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND column_name = 'watch_day';
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
