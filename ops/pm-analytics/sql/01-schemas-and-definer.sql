-- =====================================================================
-- 01. 분석용 스키마·View 소유 계정·가명 salt
--   실행: MySQL root.  __APP_DB__ 는 install 단계에서 앱 DB 이름으로 치환된다.
--   서비스 영향: 없음 (새 스키마·계정 생성만, 기존 테이블 잠금 없음, 재시작 없음)
-- =====================================================================

-- 분석용 View를 두는 스키마 (PM은 여기만 SELECT)
CREATE DATABASE IF NOT EXISTS loop_analytics
  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_0900_ai_ci;

-- 가명 salt를 두는 스키마 (PM 권한 없음, View 소유 계정만 읽음)
CREATE DATABASE IF NOT EXISTS loop_analytics_private
  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_0900_ai_ci;

-- salt는 DB 안에서 생성한다 - 파일·터미널·저장소 어디에도 남지 않는다.
-- 한 번 만들면 바꾸지 않는다 (바꾸면 모든 가명 키가 바뀌어 PM의 저장된 분석이 끊긴다).
CREATE TABLE IF NOT EXISTS loop_analytics_private.pseudo_salt (
  id         TINYINT     NOT NULL PRIMARY KEY,
  salt       CHAR(64)    NOT NULL,
  created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE = InnoDB;

INSERT IGNORE INTO loop_analytics_private.pseudo_salt (id, salt)
VALUES (1, HEX(RANDOM_BYTES(32)));

-- View 소유 계정(DEFINER): 로그인 불가(ACCOUNT LOCK), 비밀번호도 무작위로 만들고 버린다 (화면에 출력되는 값은 저장하지 않고 무시).
-- View는 SQL SECURITY DEFINER 로 이 계정 권한으로 실행되므로, PM에게 원본 테이블 권한을 줄 필요가 없다.
CREATE USER IF NOT EXISTS 'analytics_definer'@'localhost'
  IDENTIFIED BY RANDOM PASSWORD
  ACCOUNT LOCK;

GRANT SELECT ON `__APP_DB__`.* TO 'analytics_definer'@'localhost';
GRANT SELECT ON loop_analytics_private.* TO 'analytics_definer'@'localhost';

-- 확인
SELECT user, host, account_locked FROM mysql.user WHERE user = 'analytics_definer';
SHOW GRANTS FOR 'analytics_definer'@'localhost';
SELECT id, LENGTH(salt) AS salt_len, created_at FROM loop_analytics_private.pseudo_salt;  -- salt 값은 출력하지 않는다
