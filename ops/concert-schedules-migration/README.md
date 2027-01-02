# 공연 일정 구조 변경 - 데이터 이관 실행서

공연 날짜를 "시작일~종료일"에서 **공연 일정 목록(concert_schedules)** 으로 바꾸는 배포의 DB 이관 절차다.
라인업 출연일과 동행글 관람일도 DAY 번호 대신 일정 id를 가리킨다.

> **이 문서의 SQL은 로컬 MySQL 8.0(Testcontainers)에서 옛 구조 재현 + 테스트 데이터로만 검증했다.**
> 실제 dev·prod 서버의 데이터 정합성, 이상 데이터 유무, 실제 스키마는 확인하지 못했다(11절).
> dev에서 이 문서대로 끝까지 한 번 해 본 뒤 prod에 같은 순서로 적용한다.

---

## 1. 바뀌는 것

| 옛 구조 | 새 구조 | 이관 |
|---|---|---|
| `concerts.start_date~end_date` + `concert_showtimes`(날짜·시각, PK 없음) | `concert_schedules`(id, 날짜, 시각) | 기간의 **매일**을 일정으로 만들고 같은 날짜의 시각을 옮긴다. 시작일·종료일 컬럼은 그대로(이제 일정에서 계산) |
| 예전 화면: 시각 행이 없는 공연은 KOPIS 안내를 **그때그때 해석** | 해석하지 않는다 | 그런 공연만 **일회성 Java 작업**이 KOPIS 시각을 일정에 채운다 |
| `performance_days`(출연 DAY 번호) | `performance_schedules`(출연 일정 id) | 페스티벌만. DAY n → 시작일 + (n−1)일의 일정. **단독 공연은 연결하지 않는다** |
| `companion_posts.watch_day`(DAY1~4) + 유니크(user, concert, watch_day) | `companion_posts.schedule_id` + 유니크(user, schedule) | DAYn → 시작일 + (n−1)일의 일정. 연결 못 하면 이관 불가(BLOCK) |

옛 테이블·컬럼은 **정리(90) 전까지 지우지 않는다** - 구버전으로 돌아갈 수 있게.

## 2. 파일

| 파일 | 종류 | 언제 | 바꾸는 것 |
|---|---|---|---|
| `00-precheck.sql` | 사전 확인 | 전날 + 당일 | 없음(읽기 전용) |
| `10-schema.sql` | 마이그레이션 | 당일, 앱 중지 후 | 신규 테이블·컬럼 생성 |
| `20-data.sql` | 마이그레이션 | 10 다음 | 신규 테이블에 데이터 넣기(옛 테이블은 읽기만) |
| `30-verify-data.sql` | 사후 검증(관문) | 20 다음, 40 다음 | 없음 |
| `40-constraints.sql` | 마이그레이션 | 30 PASS 후 | NOT NULL·FK·유니크, watch_day NULL 허용 |
| `50-verify-schema.sql` | 사후 검증 | 40 다음 | 없음 |
| (Java) KOPIS 시각 보정 | 마이그레이션 | 50 PASS 후 | 대상 공연의 빈 시각만 채움 |
| `60-verify-kopis.sql` | 사후 검증 | 보정 다음 | 없음 |
| `05-fix-dates-template.sql` | (필요할 때만) 날짜 수정 | 합의한 경우, 10 전 | 고치기 전 값을 남기고 날짜 수정(99가 되돌린다) |
| `90-cleanup.sql` | 정리 | 관찰 기간 뒤 | 옛 테이블·컬럼 삭제(되돌릴 수 없음) |
| `95a-reverse-sync-check.sql` | 롤백 확인 | 서비스 연 뒤 되돌릴 때 | 없음 |
| `95b-reverse-sync-apply.sql` | 롤백 | 95a PASS 후 | 새 데이터를 옛 테이블에 옮김 |
| `99-rollback-before-open.sql` | 롤백 | 서비스 열기 전 실패 / 95b 다음 | 신규 구조 삭제, 옛 모양 복원 |
| `../pm-analytics/sql/07·08·96` | PM 분석 | 아래 7절 | View·권한 |

## 3. 준비

- 실행 계정: 서버에서 MySQL root (`ops/pm-analytics/tools/mysql-root.sh` - 비밀번호를 화면·인자에 남기지 않는다)
  ```bash
  cd <배포 디렉터리>            # docker-compose.yml이 있는 곳
  export APP_DB=<앱 DB 이름>    # 서버 .env의 MYSQL_DATABASE 값(파일 전체를 출력하지 말 것)
  M=ops/concert-schedules-migration
  sqlrun() { bash ops/pm-analytics/tools/mysql-root.sh "$APP_DB" < "$1" | tee -a ~/migration-$(date +%Y%m%d).log; }
  # 서버의 배포와 같은 compose 파일을 쓴다(GitHub Actions의 deploy*.yml과 같음). 운영: prod, dev 서버: dev
  DC="docker compose -f docker-compose.yml -f docker-compose.prod.yml"   # dev 서버면 docker-compose.dev.yml
  ```
  `mysql`은 문장이 실패하면 그 자리에서 멈춘다(그다음 문장은 실행되지 않는다).
- **자동 배포를 먼저 멈춘다.** `upstream`의 `main`(운영)·`dev`(dev 서버)에 push(PR 머지)되면 GitHub Actions가 곧바로
  서버에서 `git pull` 후 `$DC up -d --build`를 한다. 이관 전에 머지하면 새 코드가 이관 안 된 DB에서 스케줄러·외부 요청을 켠 채 뜬다
  (`ddl-auto: update`가 빈 새 테이블을 만든다 - 6절 '새 코드를 실수로 띄웠다면'). 그래서:
  1. 점검 전에 GitHub → Actions → 해당 배포 워크플로(`deploy.yml` 운영 / `deploy-dev.yml` dev)를 **Disable**.
  2. PR 머지는 워크플로를 끈 뒤 아무 때나 해도 된다(서버에 반영되지 않는다).
  3. 5단계의 새 jar는 워크플로와 같은 방법으로 만든다: 새 코드 커밋에서 `./gradlew build -x test` → `build/libs/*.jar`를
     서버 `~/Loop_Backend/build/libs/`에 복사(`Dockerfile.prod`가 이 jar를 이미지에 넣는다). 서버에서는 `git pull upstream <브랜치>`.
  4. 서비스를 연 뒤(7단계 끝) 워크플로를 **Enable**. 롤백(L0~L2)으로 구버전에 있는 동안에는 끈 채로 둔다
     (다음 머지가 새 코드를 다시 띄운다).
- MySQL 8.0.30 이상(PM 정리 스크립트의 `REVOKE IF EXISTS`). `00-precheck`의 첫 결과로 확인.
- 소요: 이관 SQL은 공연·동행글 수가 적어 수 초 예상. 점검 시간은 확인·배포 포함 **1시간**으로 잡는다.
- 사람: 실행 1명 + 결과 확인 1명. 각 단계 결과(PASS/FAIL 표)를 로그로 남긴다.

## 4. 전체 순서

### 0단계 - 전날 사전 확인 (서비스 중, 읽기 전용)
```bash
sqlrun $M/00-precheck.sql
```
- **BLOCK이 하나라도 0이 아니면** 이관 날짜를 잡지 않는다. 상세 목록을 9절 양식으로 보고 → 처리 방식을 정한다
  (스크립트는 이상 데이터를 고치거나 지우지 않는다. 관리자가 화면에서 고치거나, 별도 SQL을 합의해서 적용한 뒤 다시 확인).
- **B1(시작일만·종료일만 있는 공연)·B2(시작일 > 종료일)**: 이관 스크립트는 `concerts.start_date·end_date`를 바꾸지 않고
  그 값에서 일정을 만든다. 그래서 이런 공연은 만들 일정이 정해지지 않아 자동으로 고치지 않고 막는다. 고치는 방법은 둘 중 하나:
  1. (권장) 이관 전날까지 관리자가 **구버전 화면에서** 고친다 - 평소 데이터 수정이라 롤백해도 고친 값이 남는다(구버전에서도 정상값).
  2. 합의한 SQL로 점검 중에 고친다 - `05-fix-dates-template.sql`에 id와 수정 문장을 채워 3단계 확인 직후(10 전) 실행.
     고치기 전 값이 `mig_concert_dates_backup`에 남고, L0·L1 롤백(`99`)이 그 값으로 되돌린다.
- REVIEW는 상세를 보고 "예전 화면에도 안 보이던 값"인지 확인해 둔다(옮겨지지 않는다).
- `S1`(신규 구조가 이미 있음)이 0이 아니면 6절 '재실행'을 본다.

### 1단계 - 점검 시작, 쓰기 막기
1. 사용자·관리자 공지(점검 시간).
2. nginx 점검 페이지로 전환(또는 프론트 점검 모드) - 외부 요청 차단.
3. **앱 중지**: `$DC stop spring` - 이 시점부터 DB 쓰기가 없다(스케줄러 포함).

### 2단계 - 백업
```bash
bash ops/pm-analytics/tools/backup-mysql.sh      # "백업 정상"이 나와야 다음으로. 아니면 중단
```

### 3단계 - 당일 사전 확인 + PM 비교 [전]
```bash
sqlrun $M/00-precheck.sql                         # BLOCK 모두 0이어야 진행
# (B1·B2를 05로 고치기로 합의했다면 여기서 채운 05를 실행하고 00을 다시 - BLOCK 0)
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/08-concert-schedules-compare.sql > ~/pm-compare-before.tsv
```
(PM 분석 환경을 쓰지 않으면 PM 관련 명령은 건너뛴다. `~/pm-analytics-sql/`은 `render.sh`로 만든다 - 7절)

### 4단계 - 이관 SQL
```bash
sqlrun $M/10-schema.sql
sqlrun $M/20-data.sql
sqlrun $M/30-verify-data.sql                      # 모든 행 PASS + INFO 수치 = 00의 I4·I6·I10·I11
sqlrun $M/40-constraints.sql
sqlrun $M/50-verify-schema.sql                    # 모든 행 PASS
sqlrun $M/30-verify-data.sql                      # 제약 뒤에도 모두 PASS
```

### 5단계 - 새 코드 이미지 + KOPIS 시각 보정(일회성)
`spring` 서비스는 이미지를 서버에서 빌드하므로(`Dockerfile.prod`) 새로 빌드하면 구버전 이미지가 같은 이름으로 덮어써진다. **빌드 전에 구버전 이미지를 태그해 둔다**(L0·L1 롤백용).
```bash
OLD_IMAGE=$(docker inspect --format '{{.Config.Image}}' loop-spring)   # 지금 떠 있던 컨테이너의 이미지 이름
docker image tag "$OLD_IMAGE" loop-spring:before-schedules
git pull upstream <브랜치>                  # 자동 배포를 끈 상태에서(3절). 새 jar를 build/libs에 둔 뒤
$DC build spring                           # Dockerfile.prod - build/libs의 jar를 넣는다
$DC run --rm --no-deps \
  -e LOOP_SCHEDULING_ENABLED=false \
  -e LOOP_MIGRATION_KOPIS_SHOWTIMES_ENABLED=true \
  spring
```
- 스케줄러를 끄고 띄운다(메일 발송·정리 작업이 돌지 않는다). `run`은 포트를 외부에 열지 않는다.
- 끝나면 스스로 종료한다. 로그에 `KOPIS 공연 시각 보정 완료: Result[concerts=N, filledSchedules=M]`, 종료 코드 0.
  N = 00-precheck의 I6. 실패하면 종료 코드 1 - 같은 명령을 다시 실행하면 남은 공연만 처리한다.
- 새 코드가 `ddl-auto: update`로 뜨지만 4단계의 구조가 새 엔티티와 같아서 바꾸는 것이 없다(로컬 테스트로 확인).
```bash
sqlrun $M/60-verify-kopis.sql                     # 모두 PASS, K4 = I6
```

### 6단계 - PM 분석 View 갱신 + 비교 [후] (PM 환경을 쓸 때)
```bash
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/02a-definer-grants.sql
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/02-views.sql
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/03a-pm-reader-grants.sql
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/08-concert-schedules-compare.sql > ~/pm-compare-after.tsv
diff ~/pm-compare-before.tsv ~/pm-compare-after.tsv   # 7절의 '달라도 되는 것'만 달라야 한다
```

### 7단계 - 새 코드 읽기 확인(쓰기 없음) → 서비스 열기
**서비스를 열기 전까지 새 데이터가 쓰이지 않아야 L1 롤백(손실 없음)이 성립한다.** 그래서 읽기 확인은 평소 `spring` 컨테이너가 아니라
스케줄러를 끄고 서버 안에서만 접속되는 확인용 컨테이너로 한다.

| 쓰기 경로 | 확인용 컨테이너에서 |
|---|---|
| 스케줄러(메일·정리·KOPIS 동기화·AI 작업 회수 등) | `LOOP_SCHEDULING_ENABLED=false`로 꺼진다 |
| 외부 요청(사용자·관리자·nginx 경유) | 점검 페이지 + `8080`을 열지 않는다(`run`은 compose의 `ports`를 쓰지 않는다) |
| AI 워커(`/api/internal/**`) | 같은 이유로 닿지 않는다(`run`은 서비스 별칭도 받지 않는다) |
| 기동 시 러너 | `TermsVersionBackfill`(약관 버전이 빈 사용자만 - 구버전이 이미 채워 0건), `ArtistDataInitializer`(아티스트가 없을 때만 - 해당 없음). 둘 다 롤백 대상 테이블이 아니다 |
| KOPIS 보정 러너 | 켜지 않는다(5단계에서 끝남) |

1. 쓰기 없음 확인용 기준값:
   ```bash
   echo "CHECKSUM TABLE concerts, concert_schedules, performances, performance_schedules, companion_posts, concert_showtimes, performance_days;" \
     | bash ops/pm-analytics/tools/mysql-root.sh "$APP_DB" > ~/checksum-before.tsv
   ```
2. 확인용으로 띄운다(서버의 127.0.0.1:18080에만 열린다):
   ```bash
   $DC run -d --rm --no-deps --name loop-spring-check -p 127.0.0.1:18080:8080 \
     -e LOOP_SCHEDULING_ENABLED=false spring
   docker ps --format '{{.Names}} {{.Ports}}'   # loop-spring-check 127.0.0.1:18080->8080 만 있어야 한다(0.0.0.0:8080 없음)
   ```
3. 읽기 확인(GET만 부른다):
   `curl -s localhost:18080/api/concerts/<기간 공연 id>` → `showtimes[].scheduleId`가 있다,
   페스티벌 `.../lineup` → `days[].scheduleId`, 항목 `scheduleIds`가 있다. 어드민 확인이 필요하면 GET만.
4. `docker stop loop-spring-check` 후 1의 명령을 `~/checksum-after.tsv`로 다시 → `diff`가 비어 있어야 한다.
   다르면 무엇이 썼는지 확인하기 전까지 열지 않는다(L1 판단 불가 → L2 절차로 되돌린다).
5. **프론트(유저·어드민) 새 버전 배포**(점검 중) - API 요청 형식이 바뀌었다(동행 `scheduleId`, 어드민 `schedules`, 라인업 `scheduleId`).
   구버전 프론트로 서비스를 열면 동행 목록이 400이 된다. 앱 스토어 배포본이 있다면 구버전 호환 기간을 따로 정해야 한다(11절).
6. **여는 시점**: `$DC up -d spring` - 스케줄러가 켜지고 AI 워커가 붙는다. **이 명령부터 새 코드가 데이터를 쓴다 → 되돌리기는 L2.**
7. 점검 해제. 관리자 계정으로 공연 하나의 수정 화면 열기·저장(변경 없이) → 정상.
8. 자동 배포 워크플로 다시 **Enable**(3절).

### 8단계 - 관찰 기간(권장 1~2주) 뒤 정리
```bash
bash ops/pm-analytics/tools/backup-mysql.sh
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/07-concert-schedules-cleanup.sql  # 결과 비어 있어야
sqlrun $M/60-verify-kopis.sql                     # 다시 PASS 확인
sqlrun $M/90-cleanup.sql
```
이 뒤로는 구버전으로 돌아갈 수 없다(백업 복구뿐).

## 5. 판정 기준과 실패 대응

| 단계 | 정상 | 실패하면 |
|---|---|---|
| 00 | BLOCK 모두 0 | 진행하지 않음. 9절 보고 → 데이터 처리 결정 후 다시 00 |
| 10 | 오류 없음 | `99` → 원인 확인 → 10부터 |
| 20 | 오류 없음 | `99` → 10부터. (두 번 실행하면 `uq_concert_schedule_date` 중복으로 멈춘다 - 중복 데이터는 생기지 않는다) |
| 30 | 모든 행 PASS, INFO = 00 수치 | 40으로 가지 않음. FAIL 상세를 보고서에 붙이고 `99` |
| 40 | 오류 없음 | `Invalid use of NULL value` = 관람일이 빈 동행글(30의 V10) → `99`. 그 밖에도 `99` |
| 50 | 모든 행 PASS | `99` |
| 5단계 Java | 종료 코드 0, N = I6 | 같은 명령 재실행(남은 공연만). 계속 실패하면 로그 보고 → `99`로 서비스 전 롤백 가능 |
| 60 | 모두 PASS | K1이 0이 아니면 Java 재실행. K2·K3 FAIL은 보정이 다른 값을 건드린 것 → 서비스 열지 않고 `99` |
| 7단계 확인 | 응답에 scheduleId, 체크섬 같음 | 서비스 열지 않고 L1 롤백. 체크섬이 다르면 L2 절차 |

## 6. 롤백

**공통 규칙 - 되돌리는 동안 새 쓰기가 없어야 한다.** 앱(`spring`, `loop-spring-check`)을 멈춘 시점부터 구버전 기동까지
점검 페이지를 유지하고, 그 사이 새 코드를 띄우지 않는다(확인용 컨테이너 포함). 특히 L2는 `95a` 확인 → `95b` 반영 사이에
새 쓰기가 생기면 확인이 무효다 - 앱을 다시 띄웠다면 `95a`부터 다시.

| 단계 | 상황 | 방법(순서대로) | 데이터 |
|---|---|---|---|
| **L0** | 10~60 중 실패(새 코드 미기동 또는 5단계 일회성 실행만) | (6단계를 했으면 PM `96`) → `99` → 구버전 기동 → 점검 해제 | 손실 없음. 05로 고친 날짜도 되돌아간다 |
| **L1** | 7단계 읽기 확인 중 문제(확인용 컨테이너만 떴고 체크섬 같음) | `docker stop loop-spring-check` → PM `96` → `99` → 구버전 기동 | 손실 없음(쓰기 없음을 체크섬으로 확인) |
| **L2** | 7단계 6번(`up -d spring`) 이후 - 점검 해제 전이라도 | 앱 중지 → 점검 페이지 → **백업** → `95a` 모두 PASS → `95b` → PM `96` → `99` → 구버전 기동 → 구버전 프론트 → 점검 해제 | 새 쓰기를 옛 구조로 옮긴다. 05로 고친 날짜는 되돌리지 않는다(연 뒤 관리자가 고쳤을 수 있다) |
| **L2 불가** | `95a` FAIL(비연속 공연, DAY5 이상 동행글 등 옛 구조로 표현 불가) | 그 데이터를 어떻게 할지 결정하거나, 2단계 백업으로 복구 | 백업 복구 시 이관 뒤 쓰기(동행글·라인업·공연 수정 등)를 잃는다 |
| **L3** | 정리(90) 뒤 | 8단계의 90 직전 백업으로 복구 → (구버전으로 가려면) 이어서 L2 절차 | 백업 뒤 쓰기를 잃는다 |

구버전 재배포만으로 되는 시점: **L0·L1**(+ `96`·`99`). 별도 데이터 반영이 필요한 시점: **L2 이후**.

**구버전 이미지 기동**: `docker image tag loop-spring:before-schedules "$OLD_IMAGE"` 후 `$DC up -d --no-build spring`
(또는 구버전 커밋의 jar로 다시 빌드). 구버전은 스케줄러 스위치가 없어 바로 스케줄러가 켜진다 - 그래서 `99`까지 끝낸 뒤에만 띄운다.

**PM 순서 - `96`은 `99`보다 먼저**: `96`이 읽는 옛 테이블·`watch_day`는 `99` 전에도 있고(L2는 `95b`가 새 글의 `watch_day`를 채운 뒤),
`99`가 새 테이블을 지우기 전에 새 View를 없애야 '없는 테이블을 읽는 View'가 생기지 않는다. 새 테이블·컬럼 권한은 테이블을 지워도
MySQL에 남으므로 `96`이 테이블이 있을 때 회수한다. 이관 뒤 새로 설치한 PM 환경(옛 권한 없음)에서도 `96`이 옛 권한을 다시 준다.
PM 환경을 쓰지 않으면 `96`은 건너뛴다.

**백업·복구 조건 - 정리(90) 전과 후가 다르다**

| | 90 전(L0~L2) | 90 뒤(L3) |
|---|---|---|
| 옛 테이블·컬럼 | 그대로 있다(이관은 옛 값을 바꾸지 않는다) | 없다 |
| 되돌리는 수단 | 스크립트(`95a·95b·96·99`) - 백업 복구가 필요 없다 | 백업 복구뿐 |
| 백업의 역할 | 2단계 백업: L2 불가·스크립트 사고 대비. L2 시작 때 백업: `95b·99`가 중간에 잘못되면 '연 뒤 상태'로 돌아갈 지점 | 8단계 90 직전 백업이 유일한 복구 지점 |
| 복구하면 | (L2 불가일 때) 2단계 시점 = 이관 전 구조 → 바로 구버전 | 90 직전 = 새 구조 + 옛 테이블 → 새 코드로 계속하거나, L2 절차로 구버전 |
| 잃는 것 | L0·L1 없음. L2 없음(옮긴다). L2 불가 복구는 이관 뒤 쓰기 | 백업 뒤 쓰기 전부 |
| 백업 확인 | `backup-mysql.sh`의 "백업 정상" | 같음. 90은 그 확인 뒤에만, 확인과 90 사이를 짧게 |

### 재실행 규칙 (중간 실패 시)
- `00·30·50·60·95a`: 읽기 전용, 몇 번이든 실행 가능.
- `10`: 이미 만든 테이블이 있으면 그 문장에서 멈춘다 → `99` 후 다시.
- `20`: 한 번만. 실패하면 `99` → 10부터.
- `40`: 문장별로 적용된다 → 실패하면 `99` → 10부터(데이터 재생성이 빠르다).
- Java 보정: 몇 번이든 가능(`filled_at`이 없는 공연만, 빈 시각만 채운다).
- `99`: 몇 번이든 가능(있는 것만 지운다). 단 **90 뒤에는 쓸 수 없다**.
- `96`: 몇 번이든 가능. `99`보다 먼저.
- `05`: 고치기 전 값은 처음 한 번만 남는다(같은 공연을 다시 고쳐도 처음 값이 남는다).
- `95b`: 한 트랜잭션. 실패하면 자동 롤백 → 원인 확인 후 다시.
- 새 코드를 이관 전에 실수로 띄웠다면: `ddl-auto: update`가 빈 신규 테이블을 만들었을 수 있다(`00`의 S1). 앱을 멈추고 `99` 후 처음부터.

## 7. PM 분석 환경

- View 정의·권한은 이관 뒤 최종 모양으로 바뀌었다(`02-views.sql`, `02a`, `03a`). 이미 설치된 환경은 **02a → 02 → 03a 재실행**으로 갱신한다(모두 다시 실행해도 된다).
  - `v_concert_schedules`(신규): schedule_id, concert_id, show_date, start_time, day_no
  - `v_performance_schedules`(신규): performance_id, schedule_id, show_date
  - `v_concert_showtimes`, `v_performance_days`: 이름·컬럼 그대로, 새 테이블을 읽는다
  - `v_companion_posts`: watch_day는 일정 순서로 계산(같은 'DAY1' 형식), schedule_id·watch_date 추가
  - 읽기 권한: definer에 새 테이블·컬럼만(최소 권한 원칙 유지). pm_reader는 View만.
- 렌더링: `APP_DB=... PM_HOST=... bash ops/pm-analytics/sql/render.sh` (07·08·96 포함)
- **전후 비교**(`08-concert-schedules-compare.sql`): [전]·[후] 결과 diff.
  - 같아야 하는 것: [A] 전에 있던 공연의 기간 안 시각, [B] 페스티벌 출연 DAY, [C] 동행글 관람 DAY
  - 달라도 되는 것: [A] 후에만 있는 공연 = KOPIS 보정 대상(00의 I6), 전에만 있는 행 = 기간 밖·날짜 미정 시각 행(R1·R2), [B] 단독 공연의 DAY 1 행이 없어짐(정책)
- 정리 전 `07`(옛 권한 회수), 롤백 시 `96`(옛 View·권한 복원, 새 권한 회수 - **`99`보다 먼저**, 6절).

## 8. 프론트·백엔드 적용 순서

| 순서 | 무엇 | 비고 |
|---|---|---|
| 1 | 백엔드 이관 + 새 코드 기동(점검 중) | 4~7단계 |
| 2 | 프론트(유저·어드민) 새 버전 배포(점검 중) | 요청 형식이 바뀐 API: 어드민 공연 등록·수정(`schedules`), 라인업 추가·출연일·CSV(`scheduleId`·`date`), 동행 작성·목록(`scheduleId`) |
| 3 | 점검 해제 | 구버전 프론트 캐시가 남지 않게 배포 캐시 무효화 |
| 롤백 시 | 프론트도 구버전으로 | 백엔드만 되돌리면 새 프론트가 400을 받는다 |

응답은 필드가 늘기만 한 것이 많다(유저 상세 `showtimes[].scheduleId` 등). 바뀐 전체 목록은 STEP 6 프론트 전달 문서.

## 9. 이상 데이터 보고 양식

```
[공연 일정 이관 사전 확인 - dev/prod, YYYY-MM-DD HH:MM]
BLOCK: B1=?, B2=?, B3=?, B4=?, B5=?, B6=?
REVIEW: R1=?, R2=?, R3=?, R4=?, R5=?
INFO: I1~I12 (붙여넣기)
상세: (B·R 상세 결과 붙여넣기 - 공연 id·제목·날짜, 동행글 id)
제안: (건별로 - 관리자 수정 / 합의된 SQL / 그대로 두고 옮기지 않음)
```
이상 데이터는 임의로 지우거나 날짜를 정하지 않는다. BLOCK은 처리 방식이 확정되고 0이 될 때까지 이관하지 않는다.

## 10. 로컬 검증 결과 (ConcertScheduleMigrationMySqlTest, MySQL 8.0)

- 정상 데이터: 00 BLOCK 0 → 10·20 → 30 PASS(수치 일치) → 40 → 50 PASS → **새 엔티티 스키마와 구조 동일**(옛 구조 잔여분 제외) → KOPIS 보정(대상 2건, 먼저 있던 시각 덮어쓰지 않음, 재실행 변화 없음) → 60 PASS → 새 코드로 날짜·시각·출연일·관람일이 이관 전과 같음, 단독 공연 미연결, 참조 일정 삭제 FK 차단 → 90 뒤 구조가 새 엔티티와 완전히 동일.
- 이상 데이터: B1·B2·B4·B5·B6을 각각 정확한 건수로 잡음. 그대로 진행하면 30 FAIL·40 NOT NULL에서 멈춤, 옛 데이터 변화 없음, 99로 옛 구조 복원.
- 롤백: L0(99, 재실행 포함) 옛 구조·데이터 그대로. L2(새 코드가 시각 변경·동행글·라인업 작성) 95a PASS → 95b → 99 → 구버전이 읽는 값이 새 데이터를 반영, 기간 밖 옛 행 유지. 비연속 공연이 생기면 95a FAIL.
- 날짜 수정(05): 시작일만 있는 공연을 05로 하루 공연으로 고치면 B1이 0 → 이관 → 99 뒤 고치기 전 값(종료일 NULL)으로 돌아오고 백업 표도 남지 않음.
- PM: 01·02a·02·03·03a가 이관된 DB에서 설치되고, View 값이 이관 전 테이블 값과 같음. 07 뒤·90 뒤에도 View 동작.
- PM 롤백: 07로 옛 권한을 회수한 상태(= 이관 뒤 새로 설치한 환경)에서도 96 → 99 뒤 옛 View가 옛 값 그대로, 새 View·새 테이블/컬럼 권한·새 View 권한이 남지 않음. 96 재실행 가능.
- 동시성(ConcertScheduleConcurrencyMySqlTest): 일정 삭제 vs 동행글 작성·라인업 등록을 실제 두 트랜잭션으로 겹쳐도 지워진 일정을 가리키는 행이 남지 않음(나중 쪽이 409·400). 두 관리자의 동시 수정은 공연 행 쓰기 락으로 한 줄로 서서 일정과 시작일·종료일이 일치함(같은 날짜 동시 추가도 중복 없이 성공). 락 없이 공연을 읽어 다른 필드를 고치는 쓰기(포스터 업로드·새 공연 알림)와 겹쳐도 Concert의 @DynamicUpdate로 바뀐 컬럼만 UPDATE해 양쪽 변경이 모두 남음(실제 SQL 확인).

## 11. 확인하지 못한 것 (서버에서 확인 필요)

- **실제 dev·prod 데이터**: 이상 데이터 유무·건수 → 00-precheck로 확인.
- **실제 스키마**: 옛 구조는 옛 엔티티 정의를 재현한 것이다. 특히 `watch_day` 타입(ENUM 예상 - 스크립트는 실제 타입을 읽어 쓴다), `concert_showtimes`의 인덱스·FK 이름, `ddl-auto: update`로 쌓인 과거 잔여 컬럼·인덱스. → 00의 `SHOW CREATE TABLE` 결과 확인.
- **MySQL 버전·sql_mode**: 8.0.30 이상, STRICT 모드 → 00 첫 결과.
- **운영 환경에서 `$DC run`으로 띄운 일회성 실행**: 로컬 테스트는 보정 로직만 검증했다. dev에서 5단계를 먼저 해 본다.
- **자동 배포 워크플로 끄기·켜기와 수동 jar 배치**: 서버의 jar·이미지가 워크플로 배포와 같은지 dev에서 5단계로 확인한다.
- **7단계 확인용 컨테이너가 외부에서 닿지 않는지**: `docker ps`의 포트 표시, nginx가 어느 주소로 프록시하는지(`loop-spring` 컨테이너 이름·호스트 8080이면 닿지 않는다), AI 워커의 접속 주소. dev에서 확인.
- **체크섬 비교**: `CHECKSUM TABLE`은 읽기 전용이지만 큰 테이블에서는 시간이 걸린다(대상 테이블은 작다).
- **모바일 앱 등 프론트 외 클라이언트**가 있다면 구버전 요청(동행 `watchDay` 파라미터 등)이 400이 된다 - 있는지 확인.
- **AI 워커**가 payload의 `showDates`를 허용하는지(STEP 5·6 후속 작업).
