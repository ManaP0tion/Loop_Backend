-- =====================================================================
-- 02a. View 소유 계정(analytics_definer) 컬럼 단위 권한
--   실행: MySQL root.  __APP_DB__ 는 render.sh 가 앱 DB 이름으로 치환한다.
--   신규 설치: 02 다음에 실행 / 기존 환경: tools/migrate-least-privilege.sh 가 실행
--   여러 번 실행해도 된다 (GRANT는 누적, 중복 무해). 서비스 영향 없음.
--
-- 원칙: 02-views.sql 의 각 View가 SELECT·JOIN·WHERE·서브쿼리에서 실제로 참조하는 원본 컬럼만 준다.
--   - View가 가공해서만 내보내는 컬럼(email→has_email, birth_date→age_band, profile_image_url→has_profile_image,
--     ticket_url·*_url→has_*, mail_logs.to_email→user_key 매칭)도 View 계산에 필요하므로 포함된다.
--     이 계정은 로그인할 수 없고(ACCOUNT LOCK), PM에게는 View 결과만 보인다.
--   - View를 추가·수정하면 이 파일도 같이 고친다. 빠지면 그 View 조회가 오류 1356(definer lack rights)으로 실패한다.
-- =====================================================================

-- 가명 salt
GRANT SELECT (id, salt) ON loop_analytics_private.pseudo_salt TO 'analytics_definer'@'localhost';

-- 회원 (v_users, v_mail_sends)
GRANT SELECT (id, status, role, auth_provider, gender, birth_date, created_at, agreed_at,
              onboarding_completed, agreements_completed, terms_version,
              age14_agreed, terms_agreed, privacy_agreed, profile_info_agreed,
              email, profile_image_url,
              concert_reminder_email, chat_notification_email, setlist_result_email, new_concert_email)
  ON `__APP_DB__`.users TO 'analytics_definer'@'localhost';
GRANT SELECT (user_id) ON `__APP_DB__`.user_hashtags TO 'analytics_definer'@'localhost';
GRANT SELECT (user_id, consent_type, agreed, source, created_at)
  ON `__APP_DB__`.marketing_consent_history TO 'analytics_definer'@'localhost';

-- 공연·예매
GRANT SELECT (id, artist_id, venue_id, kopis_id, title, category, start_date, end_date, venue, venue_capacity,
              price, published, published_at, new_concert_notified_at, companion_status,
              ticket_url, ticket_vendors, official_site_url, instagram_url, x_url)
  ON `__APP_DB__`.concerts TO 'analytics_definer'@'localhost';
GRANT SELECT (id, concert_id, show_date, start_time) ON `__APP_DB__`.concert_schedules TO 'analytics_definer'@'localhost';
GRANT SELECT (id, concert_id, opens_at, vendors) ON `__APP_DB__`.concert_presales TO 'analytics_definer'@'localhost';
GRANT SELECT (id, concert_id, opens_at, vendors) ON `__APP_DB__`.concert_general_sales TO 'analytics_definer'@'localhost';
GRANT SELECT (id, name, address, capacity_min, capacity, latitude, longitude, lodging_visible, seat_view_url, created_at)
  ON `__APP_DB__`.venues TO 'analytics_definer'@'localhost';
GRANT SELECT (id, kopis_id, title, start_date, end_date, matched_artist_id, suggested_category, match_reason,
              status, published_concert_id, collected_at, reviewed_at)
  ON `__APP_DB__`.concert_imports TO 'analytics_definer'@'localhost';

-- 아티스트·곡·관심 등록
GRANT SELECT (id, name, name_ko, nationality, auto_fetch_concerts, itunes_artist_id, itunes_auto_linked, created_at)
  ON `__APP_DB__`.artists TO 'analytics_definer'@'localhost';
GRANT SELECT (id, artist_id, title_original, title_romanized, title_ko, sort_order, preview_url, deleted_at)
  ON `__APP_DB__`.song TO 'analytics_definer'@'localhost';
GRANT SELECT (user_id, artist_id, created_at) ON `__APP_DB__`.favorite_artists TO 'analytics_definer'@'localhost';
GRANT SELECT (user_id, concert_id, created_at) ON `__APP_DB__`.concert_scraps TO 'analytics_definer'@'localhost';

-- 셋리스트·투표
GRANT SELECT (id, concert_id, artist_id, headliner, setlist_vote_enabled, display_order, expected_song_count)
  ON `__APP_DB__`.performances TO 'analytics_definer'@'localhost';
GRANT SELECT (performance_id, schedule_id) ON `__APP_DB__`.performance_schedules TO 'analytics_definer'@'localhost';
GRANT SELECT (id, performance_id, type, tour_name, performed_on, venue_name, result_mail_sent_at)
  ON `__APP_DB__`.setlists TO 'analytics_definer'@'localhost';
GRANT SELECT (setlist_id, position, song_id) ON `__APP_DB__`.setlist_songs TO 'analytics_definer'@'localhost';
GRANT SELECT (id, user_id, performance_id, result_mail_consent, updated_at)
  ON `__APP_DB__`.setlist_votes TO 'analytics_definer'@'localhost';
GRANT SELECT (vote_id, song_id) ON `__APP_DB__`.setlist_vote_songs TO 'analytics_definer'@'localhost';

-- 동행
GRANT SELECT (id, user_id, concert_id, schedule_id, watch_style, visible, same_gender_only, created_at, updated_at)
  ON `__APP_DB__`.companion_posts TO 'analytics_definer'@'localhost';
GRANT SELECT (companion_post_id, activity) ON `__APP_DB__`.companion_post_activities TO 'analytics_definer'@'localhost';
GRANT SELECT (user_id, companion_post_id, created_at) ON `__APP_DB__`.companion_hearts TO 'analytics_definer'@'localhost';

-- 채팅 (messages.content·image_group_id, chat_rooms.name 은 주지 않는다)
GRANT SELECT (id, type, post_id, concert_id, created_at) ON `__APP_DB__`.chat_rooms TO 'analytics_definer'@'localhost';
GRANT SELECT (room_id, user_id, role, status, joined_at, left_at)
  ON `__APP_DB__`.chat_participants TO 'analytics_definer'@'localhost';
GRANT SELECT (id, room_id, sender_id, type, is_read, created_at) ON `__APP_DB__`.messages TO 'analytics_definer'@'localhost';

-- 알림·발송 (mail_logs.subject·fail_reason 은 주지 않는다)
GRANT SELECT (user_id, concert_id, type, created_at) ON `__APP_DB__`.ticket_alarms TO 'analytics_definer'@'localhost';
GRANT SELECT (to_email, type, success, sent_at) ON `__APP_DB__`.mail_logs TO 'analytics_definer'@'localhost';

-- 확인: 테이블별 부여 컬럼 수
SELECT TABLE_SCHEMA, TABLE_NAME, COUNT(*) AS granted_columns
FROM information_schema.COLUMN_PRIVILEGES
WHERE GRANTEE = '''analytics_definer''@''localhost''' AND PRIVILEGE_TYPE = 'SELECT'
GROUP BY TABLE_SCHEMA, TABLE_NAME ORDER BY TABLE_SCHEMA, TABLE_NAME;
