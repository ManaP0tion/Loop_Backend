-- =====================================================================
-- 03. PM 읽기 계정
--   실행: MySQL root (02 실행 후).  __PM_HOST__ 는 install 단계에서 check-source-ip.sh 로 확인한 출발지 IP(예: 172.18.0.1)로 치환된다.
--   127.0.0.1:13306 바인딩은 Docker 프록시를 거치므로 MySQL에는 브리지 게이트웨이 IP로 보인다 → 'localhost'로는 접속되지 않는다.
--   서비스 영향: 없음
--
--   ⚠️ CREATE USER 결과로 생성된 비밀번호가 "한 번만" 출력된다.
--      바로 비밀번호 관리 도구에 저장하고 PM에게 안전한 경로(1:1 비밀 공유)로 전달한다. 터미널 기록은 지운다.
-- =====================================================================

CREATE USER 'pm_reader'@'__PM_HOST__'
  IDENTIFIED BY RANDOM PASSWORD
  WITH MAX_USER_CONNECTIONS 3
  PASSWORD EXPIRE NEVER
  FAILED_LOGIN_ATTEMPTS 5 PASSWORD_LOCK_TIME 1;

-- 분석 스키마 SELECT만. 원본 앱 DB·salt 스키마에는 어떤 권한도 주지 않는다.
-- SHOW VIEW는 주지 않는다 (View 정의 SQL 노출 불필요)
GRANT SELECT ON loop_analytics.* TO 'pm_reader'@'__PM_HOST__';

-- 확인
SHOW GRANTS FOR 'pm_reader'@'__PM_HOST__';
