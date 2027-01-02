# 공연 일정 구조 리팩토링 - 작업 재개 문서

> 새 세션은 이 문서부터 읽는다. 명령어는 여기 적지 않고 두 문서를 따른다.
> - 운영·정식 이관 실행서: [`README.md`](README.md) (0~8단계, 롤백 L0~L3, 판정 기준)
> - 개발 서버 리허설 계획: [`REHEARSAL-DEV.md`](REHEARSAL-DEV.md) (R0~R8, 검증용 데이터, 중단 장치)
>
> 표기: **[확인]** 테스트·실측으로 확인한 사실 / **[미확인]** 아직 확인하지 못한 것 /
> **[확정]** 사용자와 합의한 정책 / **[제안]** 제안만 했고 결정되지 않은 것
>
> 작성: 2027-01-02. 보류 사유: 기존 dev 작업을 먼저 검증·운영 반영한 뒤 이 브랜치로 돌아온다.

---

## 1. 현재 작업 상태

### 1.1 브랜치·커밋
| 항목 | 값 |
|---|---|
| 작업 브랜치 | `feat-concert-schedules` (로컬에만 있음, **푸시 안 함**) |
| 기준 | upstream `dev` = `491d2c0` (Merge PR #243 ops-pm-analytics-hardening) |
| 구현 커밋 | `cefa481` feat: 공연 일정을 독립 엔티티(ConcertSchedule)로 바꾸고 라인업·동행글이 일정 ID를 참조하도록 변경 (145 files, +6234/−1490) |
| 문서 커밋 | 이 문서와 `REHEARSAL-DEV.md` (cefa481 다음 커밋) |
| 원격 | `origin` = 개인 포크(chu-dw), `upstream` = ManaP0tion (dev·main·devtemp가 upstream) |

**진행 상태 [확인]**: 커밋 완료 / 푸시·PR·머지·배포 **안 함** / 개발·운영 서버 DB 변경 **없음**(개발 서버는 읽기 전용 사전 점검만 함).

### 1.2 완료된 구현 범위 (STEP 0~8)
- 공연 기간(start/end) 대신 날짜별 **`ConcertSchedule`** (`concert_schedules`). 비연속 날짜, 시각 미정(null), DAY5 이상.
- 라인업 출연일 = `performance_schedules`(일정 ID), 동행글 관람일 = `companion_posts.schedule_id`.
- 어드민 공연 등록·수정 `schedules` 목록, 라인업·동행 API를 `scheduleId` 기준으로 변경(3절 프론트 표).
- 일정 삭제 보호(409)와 DB FK, 공통 공연 삭제(`ConcertDeletionService`), KOPIS 승인 시 일정 생성, AI payload `showDates`.
- 동시 수정: 어드민 일정 수정에 공연 행 비관적 락, `Concert`에 `@DynamicUpdate`.
- 데이터 이관·검증·롤백 SQL(`00`~`99`), PM 분석 View·권한(`ops/pm-analytics/sql` 02·02a·03a 수정, 07·08·96 신규), 일회성 KOPIS 시각 보정 러너.
- 삭제: `ConcertShowtime`, `WatchDay`, `ConcertRequestDto`, 옛 공연 등록·수정·삭제 API(`ConcertServiceImpl` 쪽)와 그 테스트.

주요 새 코드: `Concert/domain/ConcertSchedule`, `Concert/service/ConcertScheduleGuard`·`ConcertDeletionService`,
`common/exception/ConstraintViolations`, `Config/SchedulingConfig`, `ConcertImport/migration/KopisShowtimeBackfill(Runner)`,
DTO `AdminConcertScheduleRequest`·`ConcertSummaryWithShowtimesDto`·`CompanionUpdateRequestDto`.

### 1.3 최종 테스트 결과 (cefa481 기준) [확인]
| 실행 | 결과 |
|---|---|
| `./gradlew test` (H2, 더미 환경 변수 - 1.4절) | **1575개, 실패 0** |
| `TESTCONTAINERS_RYUK_DISABLED=true ./gradlew mysqlTest` (MySQL 8.0) | **33개, 실패 0** - 이관·롤백 8, 참조·FK 8, 동시성 17 |

MySQL 테스트 위치: `src/test/.../Concert/migration/ConcertScheduleMigrationMySqlTest`, `Concert/service/ConcertScheduleReferenceMySqlTest`,
`Concert/service/ConcertScheduleConcurrencyMySqlTest`. 실행 방법·주의: `src/test/java/com/loop/loop_backend/support/README.md`.

### 1.4 로컬 테스트 실행 환경 (다음 세션에서 필요)
- `contextLoads`가 `application.yaml`의 `${ENV}`를 풀어야 해서 **더미 환경 변수**가 필요하다(기존부터 그랬음 - `application-test.yaml`은 만들지 않기로 함).
  아래를 셸에서 export한 뒤 `./gradlew test` (모두 가짜 값):
  ```
  DB_URL='jdbc:h2:mem:ctx;MODE=MySQL;DB_CLOSE_DELAY=-1' DB_USERNAME=sa FRONTEND_URL=http://localhost:3000
  JWT_SECRET=dummy-jwt-secret-for-local-context-test-0123456789abcdef0123456789 KAKAO_CLIENT_ID=dummy KAKAO_CLIENT_SECRET=dummy
  KAKAO_REDIRECT_URI=http://localhost/cb KOPIS_API_KEY=dummy MAIL_HOST=localhost MAIL_PASSWORD=dummy MAIL_USERNAME=dummy
  REPORT_ADMIN_EMAIL=admin@example.com SES_MAIL_FROM=noreply@example.com SES_MAIL_HOST=localhost SES_MAIL_PASSWORD=dummy
  SES_MAIL_USERNAME=dummy SWAGGER_PASSWORD=dummy SWAGGER_USERNAME=dummy SPRING_DATA_REDIS_HOST=localhost SPRING_DATA_REDIS_PORT=6379
  ```
- MySQL 테스트는 Docker 필요. `TESTCONTAINERS_RYUK_DISABLED=true`는 **로컬 임시 조치**(Docker Hub 401 회피)이고 프로젝트 설정에 넣지 않는다.
- `./gradlew clean` 주의: `build/precheck-results/`(개발 서버 점검 원본)가 지워진다. 핵심 결과는 4절에 옮겨 두었다.

### 1.5 프론트 API 변경 (프론트 전달 필요) [확정 - 구현 완료]
공통: DAY 번호는 **날짜순 표시값**(가운데 날짜 추가 시 바뀜) → 저장·식별은 `scheduleId`. `startTime: null` = 시각 미정.

| API | 기존 | 변경 |
|---|---|---|
| 어드민 공연 등록·수정 `POST /api/admin/concerts`, `PATCH /api/admin/concerts/{id}` | `startDate`, `endDate`, `showtimes` | `schedules: [{date, startTime}]`. 순서 무관(서버 정렬), `[]` = 날짜 미정, 수정에서 필드 생략 = 기존 유지, 같은 날짜 두 번 = 400. 날짜가 같은 일정은 `scheduleId` 유지 |
| 어드민 공연 상세 `GET /api/admin/concerts/{id}` | `showtimes` | `schedules: [{scheduleId, day, date, startTime}]`, `startDate`·`endDate`는 일정에서 계산된 읽기 전용 |
| 유저 상세 `upcoming-detail`·`past-detail`, `GET /api/concerts/{id}` | `showtimes[{day, date, startTime}]` | `showtimes[]`에 `scheduleId` 추가. `GET /api/concerts/{id}`에도 `showtimes` 추가(기존 필드는 같은 깊이) |
| 유저 라인업 `GET /api/concerts/{id}/lineup` | `days[{day, date}]` | `days[{scheduleId, day, date}]`, 항목에 `days`(표시용) + `scheduleIds` |
| 라인업 추가 `POST .../lineup` | `day` | `scheduleId` |
| 출연일 변경 `PUT .../lineup/{lineupId}/days` | `{"days": [2,3]}` | `{"scheduleIds": [102,103]}` |
| 라인업 CSV | `name,day,nationality` | `name,date,nationality`(등록되지 않은 날짜는 그 행만 실패) |
| 동행 작성 `POST /api/companions` | `watchDay` | `scheduleId` 필수 |
| 동행 수정 `PUT /api/companions/{id}` | `concertId`, `watchDay` 필수 | 둘 다 받지 않음(`CompanionUpdateRequestDto`, 보내도 무시). 관람일 변경 불가 |
| 동행 목록 `watching`·`not-watching`·`all`·`me/current` | `?watchDay=DAY1` | `?scheduleId=101` |
| 동행 응답 | `watchDay` enum | `watchDay: "DAYn"` 문자열 유지 + `scheduleId`, `watchDate` |
| 하트 상세 `days` | `{"DAY1": [...]}` | 형식 유지, DAY 숫자 순서(DAY10은 DAY2 뒤), 항목에 `scheduleId`, `watchDate` |

에러 코드: `INVALID_CONCERT_SCHEDULE`(400, 이 공연의 일정이 아님·작성 중 날짜 삭제·CSV 미등록 날짜),
`CONCERT_SCHEDULE_HAS_COMPANION`(409), `CONCERT_SCHEDULE_HAS_LINEUP`(409) - 둘 다면 동행 409 우선. 409면 그 요청의 다른 변경도 반영 안 됨.
날짜 미정 공연에는 동행 작성 불가(400). **백엔드만 되돌리면 새 프론트가 400을 받는다 → 프론트·백엔드는 함께 배포·롤백.**

### 1.6 AI 워커 연동 남은 작업 (별도 작업) [확정]
- 서버는 payload에 `showDates`(yyyy-MM-dd 목록, 없으면 `[]`)를 추가했다. `startDate`·`endDate`는 유지.
  라인업 작업 = 그 출연 정보의 날짜, 셋리 작업(페스티벌) = 출연 날짜, 셋리 작업(단독) = 공연 전체 일정.
- **[미확인] AI 서버가 추가 필드를 허용하는지** - 거부하면 422로 작업 FAILED. 배포 전 확인 필요(AI 서버는 이 작업에서 수정·배포하지 않는다).
- 워커 변경 전 비연속 공연 문제: 라인업 DAY를 `날짜 − startDate + 1`로 계산(12/5·6·12 공연의 12/12가 DAY8), 빈 날도 검색, 셋리 검색 범위 섞임.
  지금 운영 데이터는 모두 연속 공연이라 영향 없음.
- 워커·어드민 할 일: 워커가 `showDates`로 검색하고 결과에 실제 날짜를 돌려준다 → 어드민은 **날짜로 `scheduleId`를 찾아** 반영하고,
  요청 뒤 일정이 바뀌어 지금 없는 날짜는 반영하지 않고 관리자에게 표시(API는 어차피 400).

---

## 2. 확정된 설계와 정책 [확정]

### 2.1 일정 엔티티와 참조
- `concert_schedules(id, concert_id, show_date NOT NULL, start_time NULL)`, 유니크 `uq_concert_schedule_date(concert_id, show_date)`,
  FK `fk_concert_schedule_concert` ON DELETE CASCADE. `show_date`·공연은 바꾸지 않는다(날짜 변경 = 삭제 후 추가).
- 라인업: `performance_schedules(performance_id, schedule_id)` - 출연 정보 쪽 CASCADE, 일정 쪽 `fk_performance_schedule_schedule` **RESTRICT**.
  **페스티벌만** 연결한다(단독 공연 출연 정보는 일정에 연결하지 않음 - 옛 DAY 1 행은 옮기지 않음).
- 동행글: `schedule_id` NOT NULL·변경 불가, FK `fk_companion_post_schedule` **RESTRICT**, 유니크 `uq_companion_user_schedule(user_id, schedule_id)`.
- DAY 번호 = `Concert.dayOf(schedule)` 날짜순 계산값(저장하지 않음). DAY4 제한 없음.

### 2.2 시작일·종료일은 파생값
- `concerts.start_date`·`end_date`는 유지하되 **`Concert.replaceSchedules`에서만** 첫날·마지막 날로 정한다(빌더·직접 설정 경로 차단).
  목록·정렬·기간 판단(예정/지난)은 이 두 값을 그대로 쓴다.

### 2.3 일정 삭제·참조 보호
- 어드민 수정에서 참조가 있는 날짜를 빼거나 바꾸면 409(동행 우선, 라인업 다음). 사전 검사(`ConcertScheduleGuard.requireUnreferenced`)가 막고,
  사전 검사를 지나친 동시 요청은 **DB FK가 막아** 같은 409로 바꾼다. 시각만 바꾸기·날짜 추가(DAY만 밀림)는 허용.
- 동행 작성: 유니크 위반 → `COMPANION_POST_ALREADY_EXISTS`, FK 위반 → `INVALID_CONCERT_SCHEDULE`(`ConstraintViolations`로 구분).
- 공연 전체 삭제는 `ConcertDeletionService` 한 곳: 채팅방 공연 id 비우기·수집 공연 삭제 표시 → 동행글 → 출연 정보 → 공연
  (RESTRICT FK 때문에 순서 고정). 어드민 공연 삭제·아티스트 삭제가 같이 쓴다.
- 페스티벌→단독 유형 변경과 라인업 날짜 삭제를 한 요청에 하면 409 → "유형 먼저 저장 후 날짜 삭제"로 안내(추가 로직 없음).

### 2.4 KOPIS 일정과 일회성 보정
- KOPIS 승인: 기간의 **모든 날짜**를 일정으로 만들고 공연 시간 안내로 시각을 정한다(못 정한 날은 null). 어드민 등록과 같은 `replaceSchedules`.
- 상세 화면의 실시간 KOPIS 문구 해석은 없앴다. 그래서 이관 전 **시각 행이 하나도 없던 공연**은 일회성으로 시각을 채운다:
  `20-data.sql`이 대상을 `mig_kopis_showtime_targets`에 표시 → `KopisShowtimeBackfillRunner`(스위치 `LOOP_MIGRATION_KOPIS_SHOWTIMES_ENABLED=true`,
  스케줄러 끔 `LOOP_SCHEDULING_ENABLED=false`)가 **빈 시각만** 채우고 끝나면 종료(0/1). 재실행하면 남은 공연만 처리. 기존 시각은 덮어쓰지 않는다.

### 2.5 비관적 락과 `@DynamicUpdate`
- **비관적 락**: `AdminConcertService.update`의 첫 DB 접근이 `ConcertRepository.findByIdForUpdate`(PESSIMISTIC_WRITE, `SELECT … FOR UPDATE`, 공연 행 하나).
  이유: 두 관리자가 동시에 수정하면 나중 저장이 옛 일정 기준으로 시작일·종료일을 계산해 일정과 어긋났다(MySQL 재현). REPEATABLE READ라
  **락이 트랜잭션의 첫 읽기여야** 락 뒤의 일정 조회가 최신이다. 일반 조회에는 락 없음. 데드락은 동시 100회에서 없었다.
- **`@DynamicUpdate`**: 포스터 업로드(`AdminController.uploadConcertPoster`)·새 공연 알림(`NewConcertNotificationService.claimDueConcerts`)은
  락 없이 읽고 다른 컬럼만 바꾸는데, 전체 컬럼 UPDATE가 읽어 둔 옛 시작일·종료일을 다시 써서 어긋났다(재현) →
  바뀐 컬럼만 UPDATE. **서로 다른 컬럼의 덮어쓰기만 막는다**(같은 컬럼 동시 수정은 마지막 커밋이 이긴다).

### 2.6 합의한 제약 (그대로 둔다)
- 락 대기 시간 초과(기본 50초) → 공통 500.
- 오래 열어 둔 어드민 화면으로 저장하면 그 화면의 목록으로 덮어쓴다(낙관적 락은 필요하면 별도 검토).
- 유형 변경 + 라인업 날짜 삭제 한 요청 = 409.
- 메일의 기간 표시, `COALESCE(end_date, start_date)` 쿼리는 그대로(PM과 나중에 논의).
- 미사용 코드(쓰이지 않는 ErrorCode 4개, `toResponseDtos`·`ConcertSort`, `validateStages`)와
  `SecurityConfig`의 `POST/PUT/DELETE /api/concerts/**` ADMIN 규칙은 그대로.

### 2.7 이번 작업에서 제외
- AI 워커 수정·배포, CI 워크플로 변경, `static/dev/admin.html`(쓰지 않는 화면), GROUP 채팅(우선순위 낮음), L2 롤백 리허설.

---

## 3. 작업 규칙 (CLAUDE.md·사용자 지시 요약)
- 코드 전에 원인·설계 의도·대안·영향 범위를 설명하고 확인을 받는다. 새 기능은 도메인 → DTO → 컨트롤러 → 서비스 → 리포지토리 순.
- 테스트는 구현이 아니라 **요구사항**을 검증한다. 테스트 삭제·조건 완화 금지.
- 커밋·푸시·머지·배포·서버 데이터 변경은 **요청할 때만**. `TestUserController.java`는 커밋하지 않는다.
- `Loop_Backend` 상위 폴더·`.env`에 접근하지 않는다(필요하면 텍스트로 안내). 운영·개발 서버에는 Claude가 직접 접속하지 않는다.
- 명시적 락 등은 먼저 재현하고 대안을 보고한 뒤 적용. 관계없는 리팩토링·영구 호환 로직 금지.

---

## 4. 개발 서버 사전 점검 결과 (2027-01-02, 읽기 전용) [확인]

원본: `build/precheck-results/precheck-dev-20270102-0425.txt`, `schema-extra-dev-20270102-0425.txt`
(**`./gradlew clean`으로 지워질 수 있다** - 아래가 핵심 요약. 실행 방법은 그때 쓴 `00-precheck.sql` + 00b 추가 쿼리이며, 00b 내용은
`REHEARSAL-DEV.md`의 스냅샷 SQL과 같은 종류의 information_schema 조회다).

### 4.1 환경
MySQL **8.0.46**, sql_mode에 `STRICT_TRANS_TABLES`, `cte_max_recursion_depth` 1000, **REPEATABLE-READ**, `innodb_lock_wait_timeout` 50,
utf8mb4 / `utf8mb4_0900_ai_ci`, InnoDB, time_zone SYSTEM(KST). 신규 구조 없음(S1 = 0/0).

### 4.2 수치
| 항목 | 값 | 판단 |
|---|---|---|
| I1 공연 / I2 기간 있음 / I3 날짜 미정 | 27 / 27 / 0 | |
| I4 만들어질 일정 / I5 시각 행 | 40 / 40 | 모든 날짜에 시각 행이 있음 |
| I6 KOPIS 보정 대상 / I7 시간 안내 있음 | 0 / 0 | 보정 경로는 빈 데이터로 지나감 |
| I8 페스티벌 출연 정보 / I9 단독 출연 정보 | 56 / 22 | |
| I10 페스티벌 출연 DAY 행 | 56 | → `performance_schedules` 56 |
| I11 동행글 | 0 | 동행 경로는 빈 데이터로 지나감 |
| I12 최장 기간 | 3일 | CTE 한도 안 |
| BLOCK B1~B6 | 모두 0 | 이관 가능 |
| REVIEW | R4(단독 공연 DAY 행) 22만, 나머지 0 | 합의 정책(단독 공연은 일정에 연결 안 함) → 수용 |

### 4.3 스키마 호환성 (이관·롤백 스크립트의 전제와 비교)
- `companion_posts.watch_day` = `enum('DAY1','DAY2','DAY3','DAY4') NOT NULL`, `concert_id`·`user_id` bigint NOT NULL.
- `companion_posts` 유니크 `uq_user_concert_watch_day(user_id, concert_id, watch_day)` - 90이 지우는 이름과 같음.
  user FK(`FKkjka323k494k7digt51sfwaxk`)는 **전용 인덱스 없이 이 유니크를 쓴다** → 40이 `uq_companion_user_schedule`을 만든 뒤에만 90이 가능,
  99는 90 전에만 가능(실행서 제약과 일치).
- `concert_showtimes(concert_id bigint, show_date date, start_time time(6) NULL)`, PK 없음, concerts FK CASCADE(Hibernate 이름).
- `performance_days` PK(performance_id, day_no), FK `fk_performance_days_performance` CASCADE(스크립트는 FK 이름을 쓰지 않음).
- `concerts.id`·`performances.id`·`users.id` bigint, 전 테이블 InnoDB·`utf8mb4_0900_ai_ci` → 10의 새 테이블 정의와 맞음.
- 남은 옛 테이블 `lineups`, `concert_products`, `concert_product_codes`(예전 기능, `ddl-auto`는 지우지 않음) - concerts FK CASCADE라 영향 없음.
- 결론: **10·20·30·40·50·60·90·95a·95b·99 모두 수정 없이 호환.** 개발 서버와 같은 DDL을 재현한 임시 MySQL에서
  검증용 데이터 생성 → 10~50 → 99 → ID 기준 정리 → 원복 비교까지 통과.

### 4.4 PM 분석 환경
- `loop_analytics`, `loop_analytics_private` 존재, View **26개** = 이관 직전 버전과 정확히 같음(이관 후 28개: `v_concert_schedules`, `v_performance_schedules` 추가).
- 실제 데이터 기준 08 전후 비교는 diff가 없어야 한다(I6·R1·R2가 0이고 [B]는 페스티벌만 비교).
- [미확인] `pm_reader`의 host 값 - 리허설 R0에서 `mysql.user`로 확인해 `render.sh`에 넣는다.

### 4.5 다시 해야 한다
- **최신 dev 반영 후, 그리고 실제 이관 직전에 사전 점검을 다시 실행한다.** 수치·스키마는 그 사이 바뀔 수 있고,
  리허설 기대값(`REHEARSAL-DEV.md` 1.3절)도 새 결과로 갱신한다. 운영 서버도 이관 전날·당일에 따로 실행한다(README 0·3단계).

---

## 5. 확정된 리허설 방향 [확정] (세부는 `REHEARSAL-DEV.md`)
- 개발 서버에서 README 0~7단계를 해 보고 **L1 롤백으로 원래 상태(구버전)로 복원하며 끝낸다.** L2 리허설은 제외.
- 검증용 데이터: KOPIS 보정 공연, 3일 페스티벌 + 동행글 3건, 날짜 미정 공연(모두 `[MIG-TEST]`·비공개·숨김).
  만든 ID를 `test-ids.env`로 기록하고 **그 ID로만** 지우며, **구버전 재기동 전에** 정리한다.
- 구버전 이미지는 이름과 **실제 이미지 ID**를 기록하고 ID에 태그(`loop-spring:before-schedules`)를 건다. 재기동 후 컨테이너 이미지 ID를 대조.
- 자동 배포(`deploy-dev.yml`) 중지 전 진행·대기 중인 실행 확인, 리허설 동안 dev 머지 금지.
- 백업 후 **네트워크 없는 임시 컨테이너에 복원**해 건수·PM View·권한 확인. PM 권한은 시작 전 기준을 남기고 끝에 비교.
- 단계 함수(`step`)가 종료 코드·ERROR·FAIL을 보고 `STOP` 파일을 남기면 다음 단계가 실행되지 않는다. 10·20·40은 중간 실패 시 재실행하지 않고 L0.
- [미확정] 테스트 계정 user id 2개, 개발 서버 중단 시간(예상 40~60분) - 리허설 전에 정한다.
- [확인] 리허설 절차의 SQL·셸 부분은 개발 서버와 같은 DDL의 임시 MySQL에서 검증했다. [미확인] 서버에서만 확인되는 것:
  새 코드 기동 시 `ddl-auto: update`가 실제 dev 스키마를 바꾸지 않는지(R5 스냅샷 비교), `docker compose run` 일회성 실행,
  확인용 컨테이너가 외부(nginx·AI 워커)에서 닿지 않는지, 실제 백업 복원 시간·디스크.

---

## 6. 작업 재개 순서

| # | 할 일 | 참고 | 완료 기준 |
|---|---|---|---|
| 1 | 기존 dev 작업이 운영에 반영됐는지 확인 | upstream `main`·`dev` 로그 | 반영 완료, dev가 안정 |
| 2 | `feat-concert-schedules`로 복귀 | `git switch feat-concert-schedules` | HEAD = 문서 커밋 |
| 3 | 최신 dev 반영·충돌 확인 (rebase 또는 merge는 그때 결정) | 특히 `Concert`·`CompanionPost`·`Performance`·`Lineup`·`AiJob`·PM SQL·`build.gradle` | 충돌 해결, 새로 생긴 일정 관련 코드가 `schedules` 규칙을 따름 |
| 4 | 전체 테스트 | 1.4절 환경 | H2·MySQL 모두 통과(개수는 늘 수 있음) |
| 5 | 개발 서버 사전 점검 재실행 | README 0단계, 4절과 비교 | BLOCK 0, 스키마 호환 재확인, 리허설 기대값 갱신 |
| 6 | 개발 서버 리허설 (R0~R7) | `REHEARSAL-DEV.md` | 각 단계 `>>> 통과`, 스키마·체크섬·PM 비교 일치 |
| 7 | L1 롤백 검증 (R8) | `REHEARSAL-DEV.md` 6.5 | 원복 비교 5종 일치, 구버전 이미지 ID로 재기동 |
| 8 | 프론트 연동 후 개발 서버 정식 이관 | README 4~7단계 + 1.5절 | 새 프론트와 함께 서비스 재개 |
| 9 | 운영 사전 점검·배포 | README 전체(자동 배포 끄기·`$DC`·점검 페이지) | 7단계까지 통과 후 점검 해제 |
| 10 | 안정화(1~2주) 뒤 옛 구조 정리 | README 8단계(백업 → 07 → 60 → 90) | 90 뒤로는 백업 복구로만 되돌릴 수 있음 |

### 6.1 배포 전 체크리스트 (요약 - 상세는 README)
- 자동 배포 워크플로 Disable(운영 `deploy.yml`, dev `deploy-dev.yml`) → 이관 → 새 jar 배치 → 확인 후 Enable.
- 구버전 이미지 태그·ID 기록, 백업 "백업 정상", MySQL 8.0.30 이상·STRICT.
- 프론트(유저·어드민) 새 버전 준비, 롤백 시 함께 되돌리기. 앱 스토어 배포본 등 구버전 클라이언트 유무 확인.
- AI 서버의 `showDates` 허용 여부 확인(1.6절).
- PM: 이관 후 02a → 02 → 03a, 되돌릴 때는 **96을 99보다 먼저**.
- devtemp를 dev/prod에 합칠 때 `TestUserController`의 `@Profile` 복원(이 브랜치는 이미 `@Profile("!docker")`).

---

## 7. 참고 파일
| 파일 | 내용 |
|---|---|
| `ops/concert-schedules-migration/00-precheck.sql` ~ `99-rollback-before-open.sql` | 이관·검증·정리·롤백 SQL (README 2절 표) |
| `ops/concert-schedules-migration/05-fix-dates-template.sql` | B1·B2(날짜 이상)를 합의해서 고칠 때만 - 고치기 전 값 백업, 99가 복원 |
| `ops/pm-analytics/sql/02·02a·03a·07·08·96` | PM View·권한 (README 7절) |
| `src/test/resources/concert-schedules-migration/legacy-schema.sql` | 테스트용 이관 전 구조 재현 |
| `build/precheck-results/` | 개발 서버 점검 원본(로컬, git 제외, clean 시 삭제) |
