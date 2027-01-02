-- =====================================================================
-- 03a. PM 읽기 계정(pm_reader) - View 26개 개별 SELECT 권한
--   실행: MySQL root.  __PM_HOST__ 는 render.sh 가 출발지 IP로 치환한다.
--   신규 설치: 03 다음에 실행 / 기존 환경: tools/migrate-least-privilege.sh 가 실행
--   여러 번 실행해도 된다. 서비스 영향 없음.
--
-- - 스키마 전체(loop_analytics.*) 권한을 주지 않으므로, 앞으로 View를 추가해도 자동으로 열리지 않는다.
--   새 View는 검토 후 여기에 한 줄 추가한다 (원본 컬럼 권한은 02a에 추가).
-- - SHOW VIEW는 주지 않는다 (View 정의 SQL 노출 불필요).
-- =====================================================================

-- 회원
GRANT SELECT ON loop_analytics.v_users                     TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_marketing_consent         TO 'pm_reader'@'__PM_HOST__';
-- 공연·예매
GRANT SELECT ON loop_analytics.v_concerts                  TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_concert_schedules         TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_concert_showtimes         TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_concert_presales          TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_concert_general_sales     TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_venues                    TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_concert_imports           TO 'pm_reader'@'__PM_HOST__';
-- 아티스트·곡·관심 등록
GRANT SELECT ON loop_analytics.v_artists                   TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_songs                     TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_favorite_artists          TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_concert_scraps            TO 'pm_reader'@'__PM_HOST__';
-- 셋리스트·투표
GRANT SELECT ON loop_analytics.v_performances              TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_performance_schedules     TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_performance_days          TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_setlists                  TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_setlist_songs             TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_setlist_votes             TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_setlist_vote_songs        TO 'pm_reader'@'__PM_HOST__';
-- 동행
GRANT SELECT ON loop_analytics.v_companion_posts           TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_companion_post_activities TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_companion_hearts          TO 'pm_reader'@'__PM_HOST__';
-- 채팅
GRANT SELECT ON loop_analytics.v_chat_rooms                TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_chat_participants         TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_chat_messages             TO 'pm_reader'@'__PM_HOST__';
-- 알림·발송
GRANT SELECT ON loop_analytics.v_ticket_alarms             TO 'pm_reader'@'__PM_HOST__';
GRANT SELECT ON loop_analytics.v_mail_sends                TO 'pm_reader'@'__PM_HOST__';

-- 확인: 26이어야 한다
SELECT COUNT(*) AS pm_view_grants FROM information_schema.TABLE_PRIVILEGES
WHERE GRANTEE = '''pm_reader''@''__PM_HOST__''' AND TABLE_SCHEMA = 'loop_analytics' AND PRIVILEGE_TYPE = 'SELECT';
