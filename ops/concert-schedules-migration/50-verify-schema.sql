-- =====================================================================
-- 50. 구조 검증 (읽기 전용) - 40 다음, 새 코드를 띄우기 전
--   판정: 모든 행이 PASS. 하나라도 FAIL이면 새 코드를 띄우지 않고 99-rollback-before-open.sql
--   (30-verify-data.sql을 다시 돌려도 된다 - 제약을 건 뒤에도 같은 결과여야 한다)
-- =====================================================================

SELECT check_id, ok, IF(ok, 'PASS', 'FAIL') AS result FROM (
  SELECT 'C1 concert_schedules 유니크(concert_id, show_date)' AS check_id,
         EXISTS (SELECT 1 FROM information_schema.statistics
                  WHERE table_schema = DATABASE() AND table_name = 'concert_schedules'
                    AND index_name = 'uq_concert_schedule_date' AND non_unique = 0) AS ok
  UNION ALL
  SELECT 'C2 concert_schedules → concerts FK(ON DELETE CASCADE)',
         EXISTS (SELECT 1 FROM information_schema.referential_constraints
                  WHERE constraint_schema = DATABASE() AND constraint_name = 'fk_concert_schedule_concert'
                    AND referenced_table_name = 'concerts' AND delete_rule = 'CASCADE')
  UNION ALL
  SELECT 'C3 performance_schedules → performances FK(ON DELETE CASCADE)',
         EXISTS (SELECT 1 FROM information_schema.referential_constraints
                  WHERE constraint_schema = DATABASE() AND constraint_name = 'fk_performance_schedule_performance'
                    AND delete_rule = 'CASCADE')
  UNION ALL
  SELECT 'C4 performance_schedules → concert_schedules FK(삭제 제한)',
         EXISTS (SELECT 1 FROM information_schema.referential_constraints
                  WHERE constraint_schema = DATABASE() AND constraint_name = 'fk_performance_schedule_schedule'
                    AND referenced_table_name = 'concert_schedules' AND delete_rule IN ('RESTRICT', 'NO ACTION'))
  UNION ALL
  SELECT 'C5 companion_posts → concert_schedules FK(삭제 제한)',
         EXISTS (SELECT 1 FROM information_schema.referential_constraints
                  WHERE constraint_schema = DATABASE() AND constraint_name = 'fk_companion_post_schedule'
                    AND referenced_table_name = 'concert_schedules' AND delete_rule IN ('RESTRICT', 'NO ACTION'))
  UNION ALL
  SELECT 'C6 companion_posts 유니크(user_id, schedule_id)',
         EXISTS (SELECT 1 FROM information_schema.statistics
                  WHERE table_schema = DATABASE() AND table_name = 'companion_posts'
                    AND index_name = 'uq_companion_user_schedule' AND non_unique = 0)
  UNION ALL
  SELECT 'C7 companion_posts.schedule_id NOT NULL',
         EXISTS (SELECT 1 FROM information_schema.columns
                  WHERE table_schema = DATABASE() AND table_name = 'companion_posts'
                    AND column_name = 'schedule_id' AND is_nullable = 'NO')
  UNION ALL
  SELECT 'C8 companion_posts.watch_day NULL 허용(새 코드는 쓰지 않는다)',
         EXISTS (SELECT 1 FROM information_schema.columns
                  WHERE table_schema = DATABASE() AND table_name = 'companion_posts'
                    AND column_name = 'watch_day' AND is_nullable = 'YES')
  UNION ALL
  SELECT 'C9 옛 테이블이 남아 있다(구버전 복귀용 - 정리 90 전까지)',
         (SELECT COUNT(*) FROM information_schema.tables
           WHERE table_schema = DATABASE() AND table_name IN ('concert_showtimes', 'performance_days')) = 2
) checks;
