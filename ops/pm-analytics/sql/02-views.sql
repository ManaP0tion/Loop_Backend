-- =====================================================================
-- 02. 분석용 View (loop_analytics)
--   실행: MySQL root (01 실행 후).  __APP_DB__ 는 install 단계에서 앱 DB 이름으로 치환된다.
--   다시 실행해도 된다 (CREATE OR REPLACE).
--   서비스 영향: 없음 (View 생성은 원본 테이블 데이터를 읽거나 잠그지 않는다)
--
-- 원칙
--   - SELECT * 금지: 컬럼을 직접 나열한다 → 원본에 민감 컬럼이 추가돼도 자동 노출되지 않는다
--   - 개인정보·인증정보·채팅 본문·자유 입력 텍스트 제외
--   - 회원·채팅방·동행 프로필·메시지·투표 id는 salt 해시 가명 키(16자)로 바꾼다 (모든 View에서 같은 값 → JOIN 가능)
--   - 공개 콘텐츠(공연·아티스트·공연장·출연·곡·셋리스트) id는 원본 그대로
--   - 회원 활동 시각은 시(hour) 단위로 자른다 (*_hour 컬럼). 어드민 화면 기록과의 1:1 대조를 어렵게 하려는 것
--   - bit(1) 불리언은 +0 으로 0/1 정수로 준다
--
-- 가명 키: LEFT(SHA2(CONCAT(salt, ':<종류>:', id), 256), 16)
--   종류 접두어(u/r/p/m/v)를 달리해 서로 다른 엔티티의 키가 우연히 같아지지 않게 한다
-- =====================================================================

USE loop_analytics;

-- ---------------------------------------------------------------------
-- 회원
-- ---------------------------------------------------------------------

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_users AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':u:', u.id), 256), 16)            AS user_key,
  u.status,
  u.role,
  u.auth_provider,
  u.gender,
  CASE
    WHEN u.birth_date IS NULL THEN NULL
    WHEN TIMESTAMPDIFF(YEAR, u.birth_date, CURDATE()) < 20 THEN 'U19'
    WHEN TIMESTAMPDIFF(YEAR, u.birth_date, CURDATE()) >= 40 THEN '40+'
    ELSE CONCAT(FLOOR(TIMESTAMPDIFF(YEAR, u.birth_date, CURDATE()) / 5) * 5, '-',
                FLOOR(TIMESTAMPDIFF(YEAR, u.birth_date, CURDATE()) / 5) * 5 + 4)
  END                                                         AS age_band,
  DATE(u.created_at)                                          AS signup_date,
  DATE(u.agreed_at)                                           AS agreed_date,
  u.onboarding_completed + 0                                  AS onboarding_completed,
  u.agreements_completed + 0                                  AS agreements_completed,
  u.terms_version,
  u.age14_agreed + 0                                          AS age14_agreed,
  u.terms_agreed + 0                                          AS terms_agreed,
  u.privacy_agreed + 0                                        AS privacy_agreed,
  u.profile_info_agreed + 0                                   AS profile_info_agreed,
  (u.email IS NOT NULL) + 0                                   AS has_email,
  (u.profile_image_url IS NOT NULL) + 0                       AS has_profile_image,
  (SELECT COUNT(*) FROM `__APP_DB__`.user_hashtags h WHERE h.user_id = u.id) AS hashtag_count,
  u.concert_reminder_email + 0                                AS concert_reminder_email,
  u.chat_notification_email + 0                               AS chat_notification_email,
  u.setlist_result_email + 0                                  AS setlist_result_email,
  u.new_concert_email + 0                                     AS new_concert_email
FROM `__APP_DB__`.users u
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_marketing_consent AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':u:', h.user_id), 256), 16)       AS user_key,
  h.consent_type,
  h.agreed + 0                                                AS agreed,
  h.source,
  CAST(DATE_FORMAT(h.created_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS created_hour
FROM `__APP_DB__`.marketing_consent_history h
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- ---------------------------------------------------------------------
-- 공연·예매 (공개 콘텐츠)
-- ---------------------------------------------------------------------

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_concerts AS
SELECT
  c.id                                     AS concert_id,
  c.artist_id,
  c.venue_id,
  c.kopis_id,
  c.title,
  c.category,
  c.start_date,
  c.end_date,
  c.venue                                  AS venue_name,
  c.venue_capacity,
  c.price,
  c.published + 0                          AS published,
  c.published_at,
  c.new_concert_notified_at,
  c.companion_status,
  (c.ticket_url IS NOT NULL) + 0           AS has_ticket_url,
  c.ticket_vendors,
  (c.official_site_url IS NOT NULL) + 0    AS has_official_site,
  (c.instagram_url IS NOT NULL) + 0        AS has_instagram,
  (c.x_url IS NOT NULL) + 0                AS has_x
FROM `__APP_DB__`.concerts c;

-- 공연 일정(날짜별 한 건). day_no는 날짜순으로 센 DAY 번호(표시값 - 가운데 날짜가 추가되면 바뀐다). 식별은 schedule_id
CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_concert_schedules AS
SELECT
  cs.id                                                                  AS schedule_id,
  cs.concert_id,
  cs.show_date,
  cs.start_time,
  ROW_NUMBER() OVER (PARTITION BY cs.concert_id ORDER BY cs.show_date)   AS day_no
FROM `__APP_DB__`.concert_schedules cs;

-- 예전 이름 그대로(공연 일정 구조 변경 전 분석 호환). 이관 전에는 concert_showtimes 테이블이었다
CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_concert_showtimes AS
SELECT cs.concert_id, cs.show_date, cs.start_time
FROM `__APP_DB__`.concert_schedules cs;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_concert_presales AS
SELECT ps.id AS presale_id, ps.concert_id, ps.opens_at, ps.vendors
FROM `__APP_DB__`.concert_presales ps;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_concert_general_sales AS
SELECT gs.id AS general_sale_id, gs.concert_id, gs.opens_at, gs.vendors
FROM `__APP_DB__`.concert_general_sales gs;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_venues AS
SELECT
  v.id                                 AS venue_id,
  v.name,
  v.address,
  v.capacity_min,
  v.capacity                           AS capacity_max,
  v.latitude,
  v.longitude,
  v.lodging_visible + 0                AS lodging_visible,
  (v.seat_view_url IS NOT NULL) + 0    AS has_seat_view,
  v.created_at
FROM `__APP_DB__`.venues v;

-- KOPIS 수집 → 관리자 검토 흐름. reject_reason(관리자 자유 입력)은 제외
CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_concert_imports AS
SELECT
  ci.id                   AS import_id,
  ci.kopis_id,
  ci.title,
  ci.start_date,
  ci.end_date,
  ci.matched_artist_id,
  ci.suggested_category,
  ci.match_reason,
  ci.status,
  ci.published_concert_id,
  ci.collected_at,
  ci.reviewed_at
FROM `__APP_DB__`.concert_imports ci;

-- ---------------------------------------------------------------------
-- 아티스트·곡·관심 등록
-- ---------------------------------------------------------------------

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_artists AS
SELECT
  a.id                                    AS artist_id,
  a.name,
  a.name_ko,
  a.nationality,
  a.auto_fetch_concerts + 0               AS auto_fetch_concerts,
  (a.itunes_artist_id IS NOT NULL) + 0    AS itunes_linked,
  a.itunes_auto_linked + 0                AS itunes_auto_linked,
  a.created_at
FROM `__APP_DB__`.artists a;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_songs AS
SELECT
  so.id                                AS song_id,
  so.artist_id,
  so.title_original,
  so.title_romanized,
  so.title_ko,
  so.sort_order,
  (so.preview_url IS NOT NULL) + 0     AS has_preview,
  (so.deleted_at IS NOT NULL) + 0      AS deleted,
  so.deleted_at
FROM `__APP_DB__`.song so;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_favorite_artists AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':u:', f.user_id), 256), 16)            AS user_key,
  f.artist_id,
  CAST(DATE_FORMAT(f.created_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS created_hour
FROM `__APP_DB__`.favorite_artists f
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_concert_scraps AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':u:', cs.user_id), 256), 16)            AS user_key,
  cs.concert_id,
  CAST(DATE_FORMAT(cs.created_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS created_hour
FROM `__APP_DB__`.concert_scraps cs
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- ---------------------------------------------------------------------
-- 셋리스트·투표
-- ---------------------------------------------------------------------

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_performances AS
SELECT
  pf.id                            AS performance_id,
  pf.concert_id,
  pf.artist_id,
  pf.headliner + 0                 AS headliner,
  pf.setlist_vote_enabled + 0      AS setlist_vote_enabled,
  pf.display_order,
  pf.expected_song_count
FROM `__APP_DB__`.performances pf;

-- 페스티벌 라인업의 출연 일정. 단독 공연 출연 정보는 일정에 연결하지 않는다(공연 일정 전체가 출연일)
CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_performance_schedules AS
SELECT ps.performance_id, ps.schedule_id, cs.show_date
FROM `__APP_DB__`.performance_schedules ps
JOIN `__APP_DB__`.concert_schedules cs ON cs.id = ps.schedule_id;

-- 예전 이름 그대로: 출연 DAY 번호(날짜순). 이관 전과 달리 단독 공연 출연 정보의 DAY 1 행은 없다
CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_performance_days AS
SELECT ps.performance_id, d.day_no
FROM `__APP_DB__`.performance_schedules ps
JOIN (SELECT id, ROW_NUMBER() OVER (PARTITION BY concert_id ORDER BY show_date) AS day_no
        FROM `__APP_DB__`.concert_schedules) d ON d.id = ps.schedule_id;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_setlists AS
SELECT
  sl.id                AS setlist_id,
  sl.performance_id,
  sl.type,
  sl.tour_name,
  sl.performed_on,
  sl.venue_name,
  sl.result_mail_sent_at
FROM `__APP_DB__`.setlists sl;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_setlist_songs AS
SELECT ss.setlist_id, ss.position, ss.song_id
FROM `__APP_DB__`.setlist_songs ss;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_setlist_votes AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':v:', sv.id), 256), 16)                 AS vote_key,
  LEFT(SHA2(CONCAT(s.salt, ':u:', sv.user_id), 256), 16)            AS user_key,
  sv.performance_id,
  sv.result_mail_consent + 0                                        AS result_mail_consent,
  CAST(DATE_FORMAT(sv.updated_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS updated_hour
FROM `__APP_DB__`.setlist_votes sv
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_setlist_vote_songs AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':v:', vs.vote_id), 256), 16)   AS vote_key,
  vs.song_id
FROM `__APP_DB__`.setlist_vote_songs vs
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- ---------------------------------------------------------------------
-- 동행 (message_to_companion 자유 입력 제외)
-- ---------------------------------------------------------------------

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_companion_posts AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':p:', cp.id), 256), 16)                 AS post_key,
  LEFT(SHA2(CONCAT(s.salt, ':u:', cp.user_id), 256), 16)            AS user_key,
  cp.concert_id,
  CONCAT('DAY', d.day_no)                                           AS watch_day,   -- 관람일의 DAY 번호(날짜순). 예전과 같은 'DAY1' 형식, DAY5 이상 가능
  cp.watch_style,
  cp.visible + 0                                                    AS visible,
  cp.same_gender_only + 0                                           AS same_gender_only,
  CAST(DATE_FORMAT(cp.created_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS created_hour,
  CAST(DATE_FORMAT(cp.updated_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS updated_hour,
  cp.schedule_id,                                                                   -- 관람일(공연 일정)
  d.show_date                                                       AS watch_date
FROM `__APP_DB__`.companion_posts cp
JOIN (SELECT id, show_date, ROW_NUMBER() OVER (PARTITION BY concert_id ORDER BY show_date) AS day_no
        FROM `__APP_DB__`.concert_schedules) d ON d.id = cp.schedule_id
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_companion_post_activities AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':p:', pa.companion_post_id), 256), 16)  AS post_key,
  pa.activity
FROM `__APP_DB__`.companion_post_activities pa
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_companion_hearts AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':u:', ch.user_id), 256), 16)            AS user_key,
  LEFT(SHA2(CONCAT(s.salt, ':p:', ch.companion_post_id), 256), 16)  AS post_key,
  CAST(DATE_FORMAT(ch.created_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS created_hour
FROM `__APP_DB__`.companion_hearts ch
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- ---------------------------------------------------------------------
-- 채팅 (본문·이미지·방 이름 제외)
-- ---------------------------------------------------------------------

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_chat_rooms AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':r:', cr.id), 256), 16)                 AS room_key,
  cr.type,
  LEFT(SHA2(CONCAT(s.salt, ':p:', cr.post_id), 256), 16)            AS post_key,   -- 동행 프로필 삭제 후엔 NULL
  cr.concert_id,
  CAST(DATE_FORMAT(cr.created_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS created_hour
FROM `__APP_DB__`.chat_rooms cr
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_chat_participants AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':r:', cp.room_id), 256), 16)            AS room_key,
  LEFT(SHA2(CONCAT(s.salt, ':u:', cp.user_id), 256), 16)            AS user_key,
  cp.role,
  cp.status,
  CAST(DATE_FORMAT(cp.joined_at, '%Y-%m-%d %H:00:00') AS DATETIME)  AS joined_hour,
  CAST(DATE_FORMAT(cp.left_at, '%Y-%m-%d %H:00:00') AS DATETIME)    AS left_hour
FROM `__APP_DB__`.chat_participants cp
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- seq_in_room: 방 안에서 몇 번째 메시지인지 (시각을 시 단위로 잘라도 순서·첫 발신자를 알 수 있게)
CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_chat_messages AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':m:', m.id), 256), 16)                  AS message_key,
  LEFT(SHA2(CONCAT(s.salt, ':r:', m.room_id), 256), 16)             AS room_key,
  LEFT(SHA2(CONCAT(s.salt, ':u:', m.sender_id), 256), 16)           AS sender_key,
  m.type,
  m.is_read + 0                                                     AS is_read,
  ROW_NUMBER() OVER (PARTITION BY m.room_id ORDER BY m.id)          AS seq_in_room,
  CAST(DATE_FORMAT(m.created_at, '%Y-%m-%d %H:00:00') AS DATETIME)  AS created_hour
FROM `__APP_DB__`.messages m
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- ---------------------------------------------------------------------
-- 알림 신청·발송
-- ---------------------------------------------------------------------

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_ticket_alarms AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':u:', ta.user_id), 256), 16)            AS user_key,
  ta.concert_id,
  ta.type,
  CAST(DATE_FORMAT(ta.created_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS created_hour
FROM `__APP_DB__`.ticket_alarms ta
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- 메일 로그에는 회원 id가 없다 → View 안에서 받는 사람 이메일을 현재 회원 이메일과 맞춰 user_key로 바꾼다.
-- 이메일 자체·제목·실패 사유는 노출하지 않는다. 일치하는 회원이 없으면(관리자 수신, 탈퇴 후 이메일 삭제 등) user_key NULL.
CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_mail_sends AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':u:',
       (SELECT MIN(u.id) FROM `__APP_DB__`.users u WHERE u.email = ml.to_email)), 256), 16) AS user_key,
  ml.type,
  ml.success + 0                                                    AS success,
  CAST(DATE_FORMAT(ml.sent_at, '%Y-%m-%d %H:00:00') AS DATETIME)    AS sent_hour
FROM `__APP_DB__`.mail_logs ml
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- 확인: 만들어진 View 목록 (26개)
SELECT TABLE_NAME FROM information_schema.VIEWS WHERE TABLE_SCHEMA = 'loop_analytics' ORDER BY TABLE_NAME;
