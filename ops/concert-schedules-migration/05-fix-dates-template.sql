-- =====================================================================
-- 05. (필요할 때만) 날짜 이상 데이터 수정 - 템플릿. 그대로 실행하지 않는다
--   00-precheck의 B1(시작일만·종료일만)·B2(시작일 > 종료일)를 어떻게 고칠지 **합의한 뒤**에만,
--   대상 id와 값을 채워서 앱을 멈춘 상태(README 1단계 이후, 10 전)에 실행한다. 고치지 않기로 했으면 실행하지 않는다.
--   고치기 전 값을 mig_concert_dates_backup에 남긴다 → 99-rollback-before-open.sql이 이 값으로 되돌린다.
--   (이관 스크립트 10~40 자체는 concerts.start_date·end_date를 바꾸지 않는다)
-- =====================================================================

CREATE TABLE IF NOT EXISTS mig_concert_dates_backup (
  concert_id bigint NOT NULL,
  start_date date   NULL,
  end_date   date   NULL,
  backed_up_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (concert_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

START TRANSACTION;

-- 1) 고칠 공연의 지금 값을 남긴다(이미 남긴 공연은 처음 값을 지킨다)
INSERT IGNORE INTO mig_concert_dates_backup (concert_id, start_date, end_date)
SELECT id, start_date, end_date FROM concerts WHERE id IN (/* 합의한 공연 id */ -1);

-- 2) 합의한 수정. 예) 시작일만 있는 공연을 하루 공연으로:
-- UPDATE concerts SET end_date = start_date WHERE id IN (/* 합의한 공연 id */ -1) AND end_date IS NULL;

COMMIT;

-- 확인: 남긴 값과 고친 값
SELECT b.concert_id, b.start_date AS before_start, b.end_date AS before_end, c.start_date, c.end_date
FROM mig_concert_dates_backup b JOIN concerts c ON c.id = b.concert_id ORDER BY b.concert_id;
