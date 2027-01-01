-- 테스트 전용: 이관 전(옛 코드) 구조를 만든다. 빈 테이블에서 실행한다.
-- 새 코드의 Hibernate 스키마에서 바뀐 부분만 옛 엔티티 정의대로 되돌린다(나머지 테이블은 두 버전이 같다).
--   concert_showtimes  : @ElementCollection List<ConcertShowtime> - PK 없음, 공연 삭제 시 CASCADE
--   performance_days   : @ElementCollection SortedSet<Integer>    - PK(performance_id, day_no), 출연 정보 삭제 시 CASCADE
--   companion_posts    : watch_day enum NOT NULL + 유니크(user_id, concert_id, watch_day)
-- 신규 구조(일정 테이블·schedule_id)는 먼저 99-rollback-before-open.sql로 지운다.
CREATE TABLE IF NOT EXISTS concert_showtimes (
  show_date  date    NOT NULL,
  start_time time(6) DEFAULT NULL,
  concert_id bigint  NOT NULL,
  KEY fk_legacy_showtime_concert (concert_id),
  CONSTRAINT fk_legacy_showtime_concert FOREIGN KEY (concert_id) REFERENCES concerts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS performance_days (
  day_no         int    NOT NULL,
  performance_id bigint NOT NULL,
  PRIMARY KEY (performance_id, day_no),
  CONSTRAINT fk_legacy_day_performance FOREIGN KEY (performance_id) REFERENCES performances (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

SET @s = IF(EXISTS (SELECT 1 FROM information_schema.columns
                     WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND column_name = 'watch_day'),
            'DO 0', 'ALTER TABLE companion_posts ADD COLUMN watch_day enum(''DAY1'',''DAY2'',''DAY3'',''DAY4'') NOT NULL');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @s = IF(EXISTS (SELECT 1 FROM information_schema.statistics
                     WHERE table_schema = DATABASE() AND table_name = 'companion_posts' AND index_name = 'uq_user_concert_watch_day'),
            'DO 0', 'ALTER TABLE companion_posts ADD UNIQUE KEY uq_user_concert_watch_day (user_id, concert_id, watch_day)');
PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;
