# 분석용 View 안내 (`loop_analytics`)

PM 분석용 읽기 전용 View 26개입니다. 정의는 [sql/02-views.sql](sql/02-views.sql), 설치는 [INSTALL.md](INSTALL.md)를 보세요.

## 공통 규칙

| 항목 | 규칙 |
|---|---|
| **가명 키** | 회원(`user_key`, `sender_key`), 채팅방(`room_key`), 동행 프로필(`post_key`), 메시지(`message_key`), 투표(`vote_key`)는 16자 가명 문자열입니다. **모든 View에서 같은 대상은 같은 키**라서 서로 JOIN할 수 있습니다. 실제 회원이나 원본 id로는 되돌릴 수 없습니다. |
| 원본 id | 공연(`concert_id`), 아티스트(`artist_id`), 공연장(`venue_id`), 출연(`performance_id`), 곡(`song_id`), 셋리스트(`setlist_id`)는 원본 번호 그대로입니다. 공개 콘텐츠이기 때문입니다. |
| **시각** | 회원 활동 시각(`*_hour`)은 **시 단위로 잘립니다** (예: 14:37 → 14:00). 같은 시간대 안에서는 순서를 알 수 없습니다(메시지는 `seq_in_room`으로 순서를 압니다). 공개 콘텐츠의 시각(공연 공개, 예매 오픈 등)은 원본 그대로입니다. |
| 불리언 | `0` / `1` |
| 제외 | 이메일, 닉네임, 생년월일, 로그인 ID, 비밀번호, 카카오 회원번호, 프로필 이미지, 채팅 본문과 이미지, 채팅방 이름, 동행 소개 문구, 해시태그 내용, 문의·신고 내용, 메일 제목과 받는 사람, 관리자 기록. 신고, 차단, 제재, 문의는 이번 범위에서 제외합니다. |

## 관계도

```mermaid
erDiagram
    v_users ||--o{ v_marketing_consent : user_key
    v_users ||--o{ v_favorite_artists : user_key
    v_users ||--o{ v_concert_scraps : user_key
    v_users ||--o{ v_ticket_alarms : user_key
    v_users ||--o{ v_setlist_votes : user_key
    v_users ||--o{ v_companion_posts : user_key
    v_users ||--o{ v_companion_hearts : user_key
    v_users ||--o{ v_chat_participants : user_key
    v_users ||--o{ v_chat_messages : "user_key = sender_key"
    v_users ||--o{ v_mail_sends : user_key

    v_artists ||--o{ v_concerts : artist_id
    v_artists ||--o{ v_songs : artist_id
    v_artists ||--o{ v_favorite_artists : artist_id
    v_artists ||--o{ v_performances : artist_id
    v_artists ||--o{ v_concert_imports : "artist_id = matched_artist_id"
    v_venues ||--o{ v_concerts : venue_id

    v_concerts ||--o{ v_concert_schedules : concert_id
    v_concerts ||--o{ v_concert_showtimes : concert_id
    v_concerts ||--o{ v_concert_presales : concert_id
    v_concerts ||--o{ v_concert_general_sales : concert_id
    v_concerts ||--o{ v_performances : concert_id
    v_concerts ||--o{ v_concert_scraps : concert_id
    v_concerts ||--o{ v_ticket_alarms : concert_id
    v_concerts ||--o{ v_companion_posts : concert_id
    v_concerts ||--o{ v_chat_rooms : concert_id
    v_concerts |o--o{ v_concert_imports : "concert_id = published_concert_id"

    v_performances ||--o{ v_performance_schedules : performance_id
    v_concert_schedules ||--o{ v_performance_schedules : schedule_id
    v_performances ||--o{ v_performance_days : performance_id
    v_performances ||--o{ v_setlists : performance_id
    v_performances ||--o{ v_setlist_votes : performance_id
    v_setlists ||--o{ v_setlist_songs : setlist_id
    v_setlist_votes ||--o{ v_setlist_vote_songs : vote_key
    v_songs ||--o{ v_setlist_songs : song_id
    v_songs ||--o{ v_setlist_vote_songs : song_id

    v_companion_posts ||--o{ v_companion_post_activities : post_key
    v_companion_posts ||--o{ v_companion_hearts : post_key
    v_companion_posts |o--o{ v_chat_rooms : post_key
    v_chat_rooms ||--o{ v_chat_participants : room_key
    v_chat_rooms ||--o{ v_chat_messages : room_key
```

### 자주 쓰는 JOIN 키
| 왼쪽 | 오른쪽 | 키 |
|---|---|---|
| 회원 | 회원 활동 View 전부 | `user_key` (메시지는 `sender_key`) |
| 공연 | 출연, 공연 시각, 예매, 스크랩, 알림, 동행, 채팅방 | `concert_id` |
| 출연 | 셋리스트, 투표 | `performance_id` |
| 투표 | 투표한 곡 | `vote_key` |
| 동행 프로필 | 활동, 하트, 채팅방 | `post_key` |
| 채팅방 | 참여자, 메시지 | `room_key` |

---

## 1. 회원

### v_users: 회원 1명당 1행 (탈퇴, 정지, 가입 미완료 포함)
| 컬럼 | 설명 | 값 |
|---|---|---|
| user_key | 회원 가명 키 | |
| status | 계정 상태 | ACTIVE, INACTIVE, SUSPENDED(정지), WITHDRAWN(탈퇴) |
| role | 권한 | USER, ADMIN (운영진·테스트 계정은 ADMIN이니 분석할 때 제외) |
| auth_provider | 가입 방식 | KAKAO, EMAIL(테스트용) |
| gender | 성별 | MALE, FEMALE, OTHER, NULL |
| age_band | 연령대 (오늘 기준) | U19, 20-24, 25-29, 30-34, 35-39, 40+, NULL |
| signup_date | 가입일 (날짜) | |
| agreed_date | 약관 동의일 | |
| onboarding_completed | 기본 프로필(온보딩) 완료 | 0/1 |
| agreements_completed | 필수 약관 동의 완료 | 0/1 |
| terms_version | 동의한 약관 버전 | |
| age14_agreed / terms_agreed / privacy_agreed / profile_info_agreed | 동의 항목별 여부 | 0/1 |
| has_email | 이메일 인증 완료 (이메일 등록) | 0/1 |
| has_profile_image | 프로필 사진 등록 | 0/1 |
| hashtag_count | 등록한 해시태그 수 (내용은 비공개) | 0~5 |
| concert_reminder_email | 예매 알림 메일 전체 설정 | 0/1 |
| chat_notification_email | 채팅 알림 메일 | 0/1 |
| setlist_result_email | 셋리스트 결과 메일 | 0/1 |
| new_concert_email | 새 공연 알림 메일 (마케팅 동의) | 0/1 |

### v_marketing_consent: 새 공연 알림(마케팅) 동의 변경 이력
| 컬럼 | 설명 | 값 |
|---|---|---|
| user_key | 회원 | |
| consent_type | 동의 종류 | NEW_CONCERT_EMAIL |
| agreed | 동의(1) 또는 철회(0) | |
| source | 변경 경로 | SETTINGS(설정 화면), WITHDRAWAL(탈퇴로 철회), LEGACY(이력 도입 전 값 이관) |
| created_hour | 변경 시각 (시 단위) | |

## 2. 공연과 예매

### v_concerts: 공연 1건당 1행 (비공개 포함)
| 컬럼 | 설명 |
|---|---|
| concert_id, artist_id, venue_id, kopis_id | 공연, 대표 아티스트(페스티벌은 NULL), 공연장, KOPIS 번호 |
| title, category | 제목 / STAGE(단독), FESTIVAL |
| start_date, end_date | 공연 기간 |
| venue_name, venue_capacity, price | 공연장 표시명, 수용 인원, 가격 문구 |
| published, published_at | 사이트 공개 여부, 공개 시각 |
| new_concert_notified_at | 새 공연 알림 메일 발송 시각 |
| companion_status | 동행 기능: NOT_OPENED, OPEN, CLOSED |
| has_ticket_url, ticket_vendors | 예매 링크 유무, 예매처 목록(JSON) |
| has_official_site, has_instagram, has_x | 공식 링크 유무 |

| View | 컬럼 | 설명 |
|---|---|---|
| v_concert_schedules | schedule_id, concert_id, show_date, start_time, day_no | 공연 일정(날짜별 한 건). day_no는 날짜순 DAY 번호(표시값 - 가운데 날짜가 추가되면 바뀐다). 이어지지 않은 날짜도 된다 |
| v_concert_showtimes | concert_id, show_date, start_time | 날짜별 시작 시각 (미정이면 NULL). 공연 일정 구조 변경 뒤에는 v_concert_schedules와 같은 데이터(호환용 이름) |
| v_concert_presales | presale_id, concert_id, opens_at, vendors | 선예매 오픈 시각, 예매처(JSON) |
| v_concert_general_sales | general_sale_id, concert_id, opens_at, vendors | 일반 예매 오픈 시각, 예매처(JSON) |
| v_venues | venue_id, name, address, capacity_min, capacity_max, latitude, longitude, lodging_visible, has_seat_view, created_at | 공연장 |
| v_concert_imports | import_id, kopis_id, title, start_date, end_date, matched_artist_id, suggested_category, match_reason, status, published_concert_id, collected_at, reviewed_at | KOPIS 자동 수집 → 검토. status: PENDING, APPROVED, REJECTED, DELETED / match_reason: 매칭 근거 |

## 3. 아티스트와 관심 등록

| View | 컬럼 | 설명 |
|---|---|---|
| v_artists | artist_id, name, name_ko, nationality, auto_fetch_concerts, itunes_linked, itunes_auto_linked, created_at | nationality: JP, KR, OVERSEAS |
| v_songs | song_id, artist_id, title_original, title_romanized, title_ko, sort_order, has_preview, deleted, deleted_at | 삭제된 곡 포함 (`deleted=1`) |
| v_favorite_artists | user_key, artist_id, created_hour | **지금 등록돼 있는 관심 아티스트만** (취소하면 행이 사라짐) |
| v_concert_scraps | user_key, concert_id, created_hour | **지금 스크랩돼 있는 것만** |

## 4. 셋리스트와 투표

| View | 컬럼 | 설명 |
|---|---|---|
| v_performances | performance_id, concert_id, artist_id, headliner, setlist_vote_enabled, display_order, expected_song_count | 출연 정보. 단독 공연은 1건. 페스티벌은 라인업 아티스트마다 1건 |
| v_performance_schedules | performance_id, schedule_id, show_date | 페스티벌 라인업의 출연 일정. 단독 공연 출연 정보는 일정에 연결하지 않는다 |
| v_performance_days | performance_id, day_no | 페스티벌 출연 DAY (1부터, 날짜순). 공연 일정 구조 변경 뒤에는 단독 공연의 DAY 1 행이 없다 |
| v_setlists | setlist_id, performance_id, type, tour_name, performed_on, venue_name, result_mail_sent_at | type: RECENT(최근 공연), PREVIOUS_VISIT(지난 내한), ACTUAL(실제) |
| v_setlist_songs | setlist_id, position, song_id | 셋리스트 곡 순서 (0부터, 앵코르 중복 가능) |
| v_setlist_votes | vote_key, user_key, performance_id, result_mail_consent, updated_hour | 출연 정보당 회원 1건. **수정하면 통째로 교체**되고, 최초 투표 시각은 남지 않음 |
| v_setlist_vote_songs | vote_key, song_id | 투표에서 고른 곡 (순서 없음) |

## 5. 동행

| View | 컬럼 | 설명 |
|---|---|---|
| v_companion_posts | post_key, user_key, concert_id, watch_day, watch_style, visible, same_gender_only, created_hour, updated_hour, schedule_id, watch_date | watch_day: 관람일의 DAY 번호('DAY1' 형식, 날짜순, DAY5 이상 가능) / schedule_id·watch_date: 관람일(공연 일정) / watch_style: ENTHUSIASTIC, NORMAL, QUIET / visible: 공개 여부 |
| v_companion_post_activities | post_key, activity | 함께 하고 싶은 활동 (여러 개): CONCERT, MEAL, PHOTO, GOODS, TALK |
| v_companion_hearts | user_key, post_key, created_hour | 하트를 누른 회원 → 받은 프로필. **취소하면 행이 사라짐** |

⚠️ 동행 프로필과 하트는 **관람일 다음 날 10시에 자동으로 삭제**됩니다(개인정보 처리방침). 그래서 지난 공연의 동행 데이터는 남지 않습니다.

## 6. 채팅

| View | 컬럼 | 설명 |
|---|---|---|
| v_chat_rooms | room_key, type, post_key, concert_id, created_hour | type: DIRECT(1:1), GROUP / post_key: 시작한 동행 프로필 (프로필이 삭제되면 NULL) |
| v_chat_participants | room_key, user_key, role, status, joined_hour, left_hour | role: HOST, MEMBER / status: ACTIVE, LEFT |
| v_chat_messages | message_key, room_key, sender_key, type, is_read, seq_in_room, created_hour | type: USER(텍스트), IMAGE, SYSTEM_LEAVE(나감), SYSTEM_REJOIN(다시 들어옴), SYSTEM_WITHDRAWN(탈퇴) / seq_in_room: 방 안의 순서(1부터) |

- "채팅 신청이나 수락" 단계는 없습니다. 채팅을 시작하면 바로 방이 생깁니다.
- 누가 먼저 걸었는지는 따로 저장하지 않습니다. **방에서 처음으로 `type = 'USER'` 또는 `'IMAGE'` 메시지를 보낸 사람**으로 추정합니다.
- 읽음은 여부(`is_read`)만 있고, 읽은 시각은 없습니다.

## 7. 알림과 발송

| View | 컬럼 | 설명 |
|---|---|---|
| v_ticket_alarms | user_key, concert_id, type, created_hour | 공연별 예매 알림 신청. type: PRESALE(선예매), GENERAL_SALE(일반 예매). **취소하면 행이 사라짐** |
| v_mail_sends | user_key, type, success, sent_hour | 메일 발송 기록. type: CONCERT_REMINDER, TICKET_ALARM, NEW_CONCERT, NEW_CHAT, UNREAD_CHAT, SETLIST_RESULT, VERIFICATION, REPORT, INQUIRY |

- `v_mail_sends.user_key`는 받는 사람 이메일을 **현재** 회원 이메일과 맞춰서 붙입니다.
- 관리자에게 가는 메일(REPORT, INQUIRY), 탈퇴 후 이메일이 지워진 회원, 이메일을 바꾸기 전에 보낸 메일은 `user_key`가 NULL입니다.

---

## 분석할 수 없거나 해석에 주의할 점

| 내용 | 이유 |
|---|---|
| 방문, 로그인, 리텐션(DAU/WAU), 화면 조회, 검색, 클릭, 유입 경로 | 저장하지 않음. 활동 기록이 있는 날을 "활동일"로 대신 볼 수는 있음 |
| 예매처 이동이나 실제 예매 | 저장하지 않음 |
| 메일 열람과 클릭 | 저장하지 않음 (발송 성공·실패만 있음) |
| 취소 이력 (관심 아티스트, 스크랩, 하트, 예매 알림) | 취소하면 행이 삭제됨. 지금 켜져 있는 상태만 볼 수 있음 |
| 알림 설정 변경 이력 | 새 공연 알림만 이력 있음 (`v_marketing_consent`) |
| 투표 수정 이력, 최초 투표 시각 | 통째로 교체되고 수정 시각만 있음 |
| 온보딩 완료 시각 | 저장하지 않음 |
| 지난 동행 데이터 | 관람일 다음 날 삭제 |
| 탈퇴 회원의 관심 아티스트, 스크랩, 투표, 알림, 동행 | 탈퇴할 때 삭제됨. 남은 회원 기준으로만 집계되니 결과가 치우칠 수 있음 |
| 가입 미완료 계정 | 7일 뒤 삭제 |
| 메일 발송 기록 | 1년 뒤 삭제 |
| 운영진과 테스트 계정 | `v_users.role = 'ADMIN'`으로 걸러 냄 |

## 예시 쿼리

```sql
-- 공연별 스크랩·예매 알림·동행 프로필 수 (ADMIN 제외)
SELECT c.concert_id, c.title,
       COUNT(DISTINCT s.user_key)  AS scrap_users,
       COUNT(DISTINCT a.user_key)  AS alarm_users,
       COUNT(DISTINCT p.post_key)  AS companion_posts
FROM v_concerts c
LEFT JOIN v_concert_scraps s   ON s.concert_id = c.concert_id
LEFT JOIN v_ticket_alarms a    ON a.concert_id = c.concert_id
LEFT JOIN v_companion_posts p  ON p.concert_id = c.concert_id
WHERE c.published = 1
GROUP BY c.concert_id, c.title
ORDER BY scrap_users DESC;

-- 가입 주차별 온보딩·이메일 인증 완료율
SELECT YEARWEEK(signup_date, 3) AS signup_week, COUNT(*) AS users,
       AVG(onboarding_completed) AS onboarding_rate, AVG(has_email) AS email_rate
FROM v_users WHERE role = 'USER'
GROUP BY signup_week ORDER BY signup_week;

-- 채팅방별 먼저 말을 건 사람과 답장 여부
SELECT m.room_key,
       MIN(CASE WHEN m.seq_in_room = f.first_seq THEN m.sender_key END) AS starter_key,
       COUNT(DISTINCT CASE WHEN m.type IN ('USER','IMAGE') THEN m.sender_key END) AS talkers
FROM v_chat_messages m
JOIN (SELECT room_key, MIN(seq_in_room) AS first_seq
      FROM v_chat_messages WHERE type IN ('USER','IMAGE') GROUP BY room_key) f
  ON f.room_key = m.room_key
GROUP BY m.room_key;
```

### 성능 참고
- 가명 키는 조회할 때마다 계산되므로 **가명 키로 JOIN하면 인덱스를 쓰지 않습니다.** 지금 데이터 규모에서는 문제가 없습니다. 그래도 큰 조회는 `concert_id` 같은 원본 id로 먼저 범위를 좁혀 주세요.
- `v_chat_messages`는 순서(`seq_in_room`)를 계산하느라 매번 전체 메시지를 읽습니다. 필요한 컬럼만 고르고 결과를 저장해 두는 편이 좋습니다.
- 운영 DB를 그대로 읽으니, **오래 걸리는 쿼리는 피하고 배포 시간에는 쓰지 말아 주세요.**

---

## 권한 구조 (관리자용)

| 계정 | 권한 | 의미 |
|---|---|---|
| `pm_reader` | 위 View 26개에 **개별** `SELECT` | 스키마 전체 권한이 아니므로, View를 새로 만들어도 자동으로 PM에게 열리지 않습니다 |
| `analytics_definer` (View 소유, 로그인 불가) | 각 View가 실제로 읽는 **원본 컬럼만** 컬럼 단위 `SELECT` | 채팅 본문, 비밀번호, 카카오 회원번호, 닉네임, 자유 입력 텍스트 컬럼에는 View 소유 계정조차 권한이 없습니다 |

View를 추가하거나 고칠 때 확인할 것:
1. `sql/02-views.sql`: View 정의 (`SELECT *` 금지, 컬럼 나열)
2. `sql/02a-definer-grants.sql`: 새로 참조하는 원본 컬럼 추가. 빠지면 조회할 때 오류 1356
3. `sql/03a-pm-reader-grants.sql`: PM에게 열 View 한 줄 추가
4. 이 문서(VIEWS.md)에 컬럼 설명 추가
5. 서버에 적용한 뒤 `tools/verify-least-privilege.sh`로 확인 (View 수가 바뀌면 스크립트의 `EXPECTED_VIEWS`도 수정)
