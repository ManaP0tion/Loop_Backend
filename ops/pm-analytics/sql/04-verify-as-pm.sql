-- =====================================================================
-- 04. PM 계정으로 접속해서 권한 검증 (DBeaver 또는 터널 너머 mysql 클라이언트에서 pm_reader로 실행)
--   [허용] 항목은 결과가 나와야 하고, [거부] 항목은 모두 ERROR 1142/1044 등 권한 오류가 나야 한다.
-- =====================================================================

-- [허용] 보이는 스키마: information_schema, loop_analytics, performance_schema(MySQL 기본, 내용 조회는 거부됨)만
SHOW DATABASES;

-- [허용] 대표 View 조회
SELECT COUNT(*) FROM loop_analytics.v_users;
SELECT * FROM loop_analytics.v_users LIMIT 5;
SELECT COUNT(*) FROM loop_analytics.v_chat_messages;
SELECT COUNT(*) FROM loop_analytics.v_mail_sends;

-- [허용] 가명 키로 JOIN 되는지 (회원별 관심 아티스트 수)
SELECT u.user_key, COUNT(f.artist_id) AS favorites
FROM loop_analytics.v_users u
LEFT JOIN loop_analytics.v_favorite_artists f ON f.user_key = u.user_key
GROUP BY u.user_key LIMIT 5;

-- [거부] 원본 테이블 (앱 DB 이름을 넣어서 실행)
-- SELECT email FROM <앱DB>.users LIMIT 1;
-- [거부] salt
SELECT salt FROM loop_analytics_private.pseudo_salt;
-- [거부] 쓰기
CREATE TABLE loop_analytics.t (id INT);
-- [거부] View 정의 조회
SHOW CREATE VIEW loop_analytics.v_users;
