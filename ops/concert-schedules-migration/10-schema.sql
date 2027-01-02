-- =====================================================================
-- 10. 신규 구조 만들기 (옛 테이블·컬럼은 그대로 둔다)
--   실행: 00-precheck의 BLOCK이 모두 0이고, 앱을 멈춘 뒤(README 3단계)
--   정의는 새 코드의 엔티티가 MySQL 8.0에서 만드는 것과 같다(ConcertScheduleMigrationMySqlTest가 비교한다)
--   → 새 코드가 ddl-auto: update로 떠도 더 바꿀 것이 없다.
--   실패하면: 만들어진 것만 남는다. 99-rollback-before-open.sql로 지우고 처음부터 다시 한다.
-- =====================================================================

-- 공연 일정: 날짜마다 한 건, 같은 공연에 같은 날짜는 한 번만. 공연이 지워지면 함께 지워진다
CREATE TABLE concert_schedules (
  show_date  date      NOT NULL,
  start_time time(6)   DEFAULT NULL,
  concert_id bigint    NOT NULL,
  id         bigint    NOT NULL AUTO_INCREMENT,
  PRIMARY KEY (id),
  UNIQUE KEY uq_concert_schedule_date (concert_id, show_date),
  CONSTRAINT fk_concert_schedule_concert FOREIGN KEY (concert_id) REFERENCES concerts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 페스티벌 라인업의 출연 일정. 출연 정보가 지워지면 연결도 지워지고, 연결이 있는 일정은 지울 수 없다(RESTRICT)
CREATE TABLE performance_schedules (
  performance_id bigint NOT NULL,
  schedule_id    bigint NOT NULL,
  PRIMARY KEY (performance_id, schedule_id),
  KEY fk_performance_schedule_schedule (schedule_id),
  CONSTRAINT fk_performance_schedule_performance FOREIGN KEY (performance_id) REFERENCES performances (id) ON DELETE CASCADE,
  CONSTRAINT fk_performance_schedule_schedule FOREIGN KEY (schedule_id) REFERENCES concert_schedules (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 동행글의 관람일. 데이터를 채운 뒤(20) NOT NULL·FK·유니크를 건다(40)
ALTER TABLE companion_posts ADD COLUMN schedule_id bigint NULL;

-- KOPIS 공연 시각 보정 대상(이관 전 시각 행이 하나도 없던 공연). 일회성 Java 작업이 처리한 공연에 filled_at을 남긴다
-- (검증 60에서 대상·처리 결과를 확인하려고 지우지 않는다). 정리(90)에서 테이블을 지운다
CREATE TABLE mig_kopis_showtime_targets (
  concert_id bigint   NOT NULL,
  filled_at  datetime NULL,
  PRIMARY KEY (concert_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
