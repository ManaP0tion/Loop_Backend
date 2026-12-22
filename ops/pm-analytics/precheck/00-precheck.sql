-- PM 분석 환경 설치 전 DB 점검 (읽기 전용)
-- 실행: APP_DB=<앱DB> bash ops/pm-analytics/tools/mysql-root.sh "$APP_DB" < ops/pm-analytics/precheck/00-precheck.sql
-- 비밀번호 해시(authentication_string)는 조회하지 않는다.

SELECT VERSION() AS mysql_version, DATABASE() AS app_db, @@default_storage_engine AS engine;

-- 1) 이번 작업에서 만들 이름이 이미 있는지 (모두 0이어야 함)
SELECT 'schema' AS kind, COUNT(*) AS cnt FROM information_schema.SCHEMATA
 WHERE SCHEMA_NAME IN ('loop_analytics', 'loop_analytics_private')
UNION ALL
SELECT 'user', COUNT(*) FROM mysql.user WHERE user IN ('pm_reader', 'analytics_definer');

-- 2) 기존 계정 목록 (user, host만)
SELECT user, host, account_locked FROM mysql.user ORDER BY user, host;

-- 3) View가 참조하는 테이블·컬럼 실제 존재 여부와 타입
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN (
    'users', 'user_hashtags', 'marketing_consent_history',
    'concerts', 'concert_showtimes', 'concert_presales', 'concert_general_sales', 'venues', 'concert_imports',
    'artists', 'song', 'favorite_artists', 'concert_scraps', 'ticket_alarms',
    'performances', 'performance_days', 'setlists', 'setlist_songs', 'setlist_votes', 'setlist_vote_songs',
    'companion_posts', 'companion_post_activities', 'companion_hearts',
    'chat_rooms', 'chat_participants', 'messages', 'mail_logs')
ORDER BY TABLE_NAME, ORDINAL_POSITION;

-- 4) 엔티티에 없는 (예전) 테이블 확인용 - 전체 테이블과 대략적 행 수
SELECT TABLE_NAME, TABLE_ROWS, ROUND(DATA_LENGTH / 1024 / 1024, 1) AS data_mb
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'
ORDER BY TABLE_NAME;

-- 5) enum 실제 값 (문서와 대조)
SELECT 'messages.type' AS col, type AS val, COUNT(*) AS cnt FROM messages GROUP BY type
UNION ALL SELECT 'chat_participants.role', role, COUNT(*) FROM chat_participants GROUP BY role
UNION ALL SELECT 'chat_participants.status', status, COUNT(*) FROM chat_participants GROUP BY status
UNION ALL SELECT 'chat_rooms.type', type, COUNT(*) FROM chat_rooms GROUP BY type
UNION ALL SELECT 'ticket_alarms.type', type, COUNT(*) FROM ticket_alarms GROUP BY type
UNION ALL SELECT 'mail_logs.type', type, COUNT(*) FROM mail_logs GROUP BY type
UNION ALL SELECT 'marketing.consent_type', consent_type, COUNT(*) FROM marketing_consent_history GROUP BY consent_type
UNION ALL SELECT 'marketing.source', source, COUNT(*) FROM marketing_consent_history GROUP BY source
UNION ALL SELECT 'users.status', status, COUNT(*) FROM users GROUP BY status;

-- 6) users.email 인덱스 여부 (메일 발송 View 성능 참고)
SELECT INDEX_NAME, COLUMN_NAME, NON_UNIQUE FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME = 'email';
