# 개발 서버 이관 리허설 실행 계획 (공연 일정 구조 변경)

실행서(README.md)의 0~7단계를 개발 서버에서 그대로 해 보고, **L1 롤백으로 원래 상태로 되돌리며 끝낸다.**
L2(서비스를 연 뒤 롤백)는 이번 범위가 아니다. 서버 접속·실행은 담당자가 직접 한다.

- 결과는 단계마다 `$R/logs/<단계>.txt`에 남는다. 실패하면 `$R/STOP`이 생기고, 그 뒤 단계 함수는 실행되지 않는다.
- 검증용 데이터는 비공개 공연 3건 + 숨긴 동행글 3건. 만든 ID를 기록해 **그 ID로만** 지우고, **구버전 재기동 전에** 지운다.
- 명령은 한 블록씩 실행하고 `>>> ... 통과`를 확인한 뒤 다음으로 간다. `!!!`가 나오면 멈추고 7절(실패 대응)로 간다.

---

## 0. 리허설 전에 다시 할 것 (최신 dev 반영 후)

이 문서의 기대값은 2027-01-02 사전 점검(`build/precheck-results/`) 기준이다. 일정 변경 브랜치에 최신 dev를 반영했으면:

1. 로컬 전체 테스트: `./gradlew test`(더미 env) + `TESTCONTAINERS_RYUK_DISABLED=true ./gradlew mysqlTest` 모두 통과.
2. dev에서 새로 생긴 엔티티·컬럼이 `companion_posts`·`concerts`·`performances`·`concert_showtimes`·`performance_days`를 바꾸는지 확인
   (바꾸면 이관 스크립트와 아래 검증용 데이터 INSERT의 NOT NULL 컬럼을 다시 본다).
3. 개발 서버 사전 점검(00-precheck + 00b)을 다시 실행 → 아래 "기대값"(1.3절)의 실제 데이터 수치를 새 결과로 바꾼다.
4. jar·ops 묶음은 반영 후의 커밋으로 다시 만든다(R0).

## 1. 기준

### 1.1 사람·시간
- 실행 1명 + 확인 1명. 예상 40~60분(백업 복구 확인 포함). dev 중단 공지(프론트·AI 워커가 502를 받는다).
- 그 시간 동안 **dev 브랜치 머지 금지**(자동 배포를 꺼 두면 그 사이 머지된 커밋은 나중에도 자동 배포되지 않는다 - 8절).

### 1.2 테스트 계정
- 동행글 작성자로 쓸 팀 테스트 계정 user id 2개(A, B). 실제 사용자 계정은 쓰지 않는다.

### 1.3 기대값 (2027-01-02 점검 기준 - 0절 3번 후 갱신)

| 항목 | 실제 데이터 | 검증용 데이터 포함 |
|---|---|---|
| I1 공연 / I2 기간 / I3 날짜 미정 | 27 / 27 / 0 | 30 / 29 / 1 |
| I4 일정 / I5 시각 행 | 40 / 40 | 46 / 43 |
| I6 KOPIS 보정 대상 / I7 시간 안내 있음 | 0 / 0 | 1 / 1 |
| I10 페스티벌 출연 DAY / I11 동행글 | 56 / 0 | 56 / 3 |
| BLOCK B1~B6 | 0 | 0 |
| REVIEW | R4 = 22만 | R4 = 22만 |
| KOPIS 보정 | - | `Result[concerts=1, filledSchedules=2]`, 재실행 `concerts=0` |
| 60 | - | K1~K3 PASS, K4 1, K5 2, K6 1 |
| PM View 수 | 이관 전 26 → 후 28 → 롤백 26 | 같음 |

---

## 2. R0 준비 (서비스 중, 쓰기 없음)

### 2.1 로컬(Mac)
```bash
cd ~/Desktop/loop/Loop_Backend && git log -1 --oneline && git status -sb   # 리허설할 커밋, 변경 없음
./gradlew bootJar && ls build/libs/                                          # jar 1개. clean 금지(build/precheck-results 보존)
tar czf ~/mig-rehearsal-ops.tgz ops/concert-schedules-migration ops/pm-analytics/sql
ssh -i <키> <사용자>@<dev-host> 'mkdir -p ~/mig-rehearsal/{logs,snap,old-jar,new-jar} && chmod -R 700 ~/mig-rehearsal'
scp -i <키> ~/mig-rehearsal-ops.tgz <사용자>@<dev-host>:~/mig-rehearsal/
scp -i <키> build/libs/*.jar <사용자>@<dev-host>:~/mig-rehearsal/new-jar/
```

### 2.2 자동 배포 멈추기 (GitHub, 저장소 관리 권한 필요)
```bash
REPO=ManaP0tion/Loop_Backend
gh run list -R $REPO -w deploy-dev.yml -L 5            # STATUS에 in_progress·queued가 없어야 한다
gh workflow disable deploy-dev.yml -R $REPO
gh workflow list -R $REPO --all | grep -i dev          # "Deploy to DEV EC2  disabled_manually"
```
- `in_progress`가 있으면 **끝날 때까지 기다린다**(배포 도중 취소하면 서버가 반쯤 배포된 상태로 남을 수 있다). 끝난 뒤 그 배포가 정상인지 확인.
- `queued`는 `gh run cancel <run-id> -R $REPO`로 취소하거나 시작·완료를 기다린다.
- 끄기는 이미 시작된 실행을 멈추지 않는다 → 끈 뒤 `gh run list`를 한 번 더, R1 직전에 한 번 더 확인.
- (gh가 없으면 GitHub → Actions → Deploy to DEV EC2 → 실행 목록 확인 → ··· → Disable workflow)

### 2.3 서버: 환경 블록 (SSH 세션을 새로 열 때마다 다시 실행)
```bash
cd ~/mig-rehearsal && [ -d ops ] || tar xzf mig-rehearsal-ops.tgz
export R=~/mig-rehearsal M=~/mig-rehearsal/ops/concert-schedules-migration
export APP_DB=$(docker exec loop-mysql printenv MYSQL_DATABASE); echo "APP_DB=$APP_DB"
DC="docker compose --project-directory $HOME/Loop_Backend -f $HOME/Loop_Backend/docker-compose.yml -f $HOME/Loop_Backend/docker-compose.dev.yml"
mysqlroot() { bash ~/Loop_Backend/ops/pm-analytics/tools/mysql-root.sh "$@"; }
mysqlraw()  { docker exec -i loop-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 -N -B "$@"' sh "$@"; }
stop_if_blocked() { if [ -e "$R/STOP" ]; then echo "!!! STOP 상태: $(cat "$R/STOP") - 7절 실패 대응만 진행"; return 1; fi; }
block() { echo "$1" > "$R/STOP"; echo "!!! 중단: $1 - 다음 단계로 가지 말고 7절로"; return 1; }
step() {   # step <이름> <sql파일> [ro] : 종료 코드≠0, ERROR, FAIL 중 하나라도 있으면 STOP을 남기고 1
  stop_if_blocked || return 1
  local name=$1 f=$2 out=$R/logs/$1.txt rc
  echo "### $name $(date '+%F %T')" >> $R/logs/run.log
  if [ "${3:-}" = ro ]; then { echo "SET SESSION TRANSACTION READ ONLY;"; cat "$f"; } | mysqlroot "$APP_DB" > "$out" 2>&1
  else mysqlroot "$APP_DB" < "$f" > "$out" 2>&1; fi
  rc=$?; cat "$out" >> $R/logs/run.log
  if [ $rc -ne 0 ] || grep -qE '^ERROR|\| FAIL ' "$out"; then grep -nE '^ERROR|\| FAIL ' "$out"; block "$name 실패(rc=$rc)"; return 1; fi
  echo ">>> $name 통과 (결과: $out)"
}
same() {   # same <기준> <비교> <이름> : 다르면 STOP
  if diff -q "$1" "$2" >/dev/null; then echo ">>> $3 같음"; else diff "$1" "$2" | head -30; block "$3 다름"; return 1; fi
}
counts() { grep -E '^\| (S1|I[0-9]+|B[0-9]|R[0-9]) ' "$1" | sed -E 's/ +/ /g'; }   # 00-precheck의 수치 줄만
[ -e $R/test-ids.env ] && source $R/test-ids.env && echo "검증용 ID: CK=$CK CF=$CF CU=$CU P=$P1,$P2,$P3"
[ -e $R/pm-host.txt ] && export PM_HOST=$(cat $R/pm-host.txt)
```
- 비밀번호는 명령에 나오지 않는다(컨테이너 안에서 `MYSQL_ROOT_PASSWORD`를 읽는다). `.env`는 열지 않는다.
- `00-precheck` 전체 출력은 전후 diff하지 않는다(`SHOW CREATE TABLE`의 AUTO_INCREMENT, 정렬 없는 조회가 섞여 있다).
  수치는 `counts`로, 구조는 정렬된 스냅샷(`snap.sql`)으로 비교한다.

### 2.4 서버: PM 계정·권한 확인, 렌더링, 스냅샷 SQL
```bash
mysqlroot -e "SELECT user, host, account_locked FROM mysql.user WHERE user IN ('pm_reader','analytics_definer');"
# pm_reader host가 하나여야 한다. 그 값을 기록
echo "<pm_reader host>" > $R/pm-host.txt && export PM_HOST=$(cat $R/pm-host.txt)
APP_DB=$APP_DB PM_HOST=$PM_HOST OUT_DIR=$R/pm-sql bash $R/ops/pm-analytics/sql/render.sh     # 파일 12개, 자리표시자 오류 없음
grants() { mysqlroot -e "SHOW GRANTS FOR 'analytics_definer'@'localhost'; SHOW GRANTS FOR 'pm_reader'@'$PM_HOST';"; }
grants > $R/snap/grants-real.txt && grep -c GRANT $R/snap/grants-real.txt
cat > $R/snap.sql <<'SQL'
SELECT table_name, column_name, column_type, is_nullable, column_default FROM information_schema.columns
 WHERE table_schema = DATABASE() ORDER BY table_name, column_name;
SELECT table_name, index_name, non_unique, seq_in_index, column_name FROM information_schema.statistics
 WHERE table_schema = DATABASE() ORDER BY table_name, index_name, seq_in_index;
SELECT constraint_name, table_name, referenced_table_name, delete_rule FROM information_schema.referential_constraints
 WHERE constraint_schema = DATABASE() ORDER BY constraint_name;
SQL
pmviews() { mysqlraw -e "SELECT COUNT(*) FROM information_schema.views WHERE table_schema = 'loop_analytics';"; }
pmviews    # 26
```
- 정상: 두 계정 존재·잠기지 않음, 렌더링 12개, `grants-real.txt`에 GRANT 줄이 있음, View 26.
- 중단: pm_reader가 없거나 host가 여러 개 → PM 단계(R6·R8의 PM)를 어떻게 할지 정한 뒤 진행.

### 2.5 서버: 검증용 데이터 SQL 준비 (아직 실행하지 않는다)
```bash
cat > $R/mig-test-data.sql <<'SQL'
-- [MIG-TEST] 검증용 데이터 - 한 트랜잭션. 중간에 실패하면 mysql이 멈추고 연결이 끊기며 전부 롤백된다
START TRANSACTION;
INSERT INTO concerts (title, category, published, companion_status, start_date, end_date, showtime)
VALUES ('[MIG-TEST] KOPIS 보정', 'STAGE', 0, 'NOT_OPENED', '2027-03-06', '2027-03-08', '토요일(17:00), 일요일(16:00)');
SET @ck = LAST_INSERT_ID();
INSERT INTO concerts (title, category, published, companion_status, start_date, end_date)
VALUES ('[MIG-TEST] 동행 페스티벌', 'FESTIVAL', 0, 'OPEN', '2027-03-13', '2027-03-15');
SET @cf = LAST_INSERT_ID();
INSERT INTO concerts (title, category, published, companion_status)
VALUES ('[MIG-TEST] 날짜 미정', 'STAGE', 0, 'NOT_OPENED');
SET @cu = LAST_INSERT_ID();
INSERT INTO concert_showtimes (concert_id, show_date, start_time)
VALUES (@cf, '2027-03-13', '15:00'), (@cf, '2027-03-14', '15:00'), (@cf, '2027-03-15', '14:00');
INSERT INTO companion_posts (created_at, updated_at, same_gender_only, visible, watch_day, watch_style, concert_id, user_id)
VALUES (NOW(6), NOW(6), 0, 0, 'DAY1', 'NORMAL', @cf, __USER_A__);
SET @p1 = LAST_INSERT_ID();
INSERT INTO companion_posts (created_at, updated_at, same_gender_only, visible, watch_day, watch_style, concert_id, user_id)
VALUES (NOW(6), NOW(6), 0, 0, 'DAY3', 'NORMAL', @cf, __USER_A__);
SET @p2 = LAST_INSERT_ID();
INSERT INTO companion_posts (created_at, updated_at, same_gender_only, visible, watch_day, watch_style, concert_id, user_id)
VALUES (NOW(6), NOW(6), 0, 0, 'DAY2', 'NORMAL', @cf, __USER_B__);
SET @p3 = LAST_INSERT_ID();
COMMIT;
SELECT 'CK', @ck UNION ALL SELECT 'CF', @cf UNION ALL SELECT 'CU', @cu
UNION ALL SELECT 'P1', @p1 UNION ALL SELECT 'P2', @p2 UNION ALL SELECT 'P3', @p3;
SQL
sed -i -e 's/__USER_A__/<A의 user id>/g' -e 's/__USER_B__/<B의 user id>/g' $R/mig-test-data.sql
grep -c '__USER_' $R/mig-test-data.sql    # 0
```
- C_K(3/6 토·3/7 일·3/8 월, 시각 행 없음) → KOPIS 보정 대상. 기대: 17:00 / 16:00 / 미정.
- C_F(3일 페스티벌, 시각 행 있음) + 동행글 A-DAY1, A-DAY3, B-DAY2 → 관람일 연결·유니크·FK 보호·롤백 복원.
- C_U(날짜 없음) → 일정 0개.
- 영향: dev DB에만. 어드민 목록에 `[MIG-TEST]` 비공개 공연 3건이 보이고 사용자 화면에는 안 보인다. SQL 입력이라 메일·Discord가
  나가지 않는다(새 공연 메일은 공개 공연만). 정리 전까지 PM View에도 보인다. AUTO_INCREMENT 값은 소모된다.

---

## 3. R1 앱 중지 + 구버전 이미지·jar 기록

```bash
gh run list -R ManaP0tion/Loop_Backend -w deploy-dev.yml -L 3    # (로컬에서) 새 실행 없음 확인
$DC stop spring && docker ps -a --format '{{.Names}}\t{{.Status}}' | grep -E '^loop-spring'   # Exited
docker inspect --format '{{.Config.Image}}' loop-spring | tee $R/old-image-name.txt   # 이미지 이름(태그)
docker inspect --format '{{.Image}}'        loop-spring | tee $R/old-image-id.txt     # 컨테이너가 실제로 쓰던 이미지 ID
[ "$(docker image inspect --format '{{.Id}}' "$(cat $R/old-image-name.txt)")" = "$(cat $R/old-image-id.txt)" ] \
  && echo ">>> 이름과 ID 일치" || echo "!!! 이름이 다른 이미지를 가리킨다 - ID 기준으로 복원한다(아래 태그는 ID로 건다)"
docker image tag "$(cat $R/old-image-id.txt)" loop-spring:before-schedules
docker image inspect --format '{{.Id}}' loop-spring:before-schedules    # old-image-id.txt와 같아야 한다
cp ~/Loop_Backend/build/libs/*.jar $R/old-jar/ && ls -l $R/old-jar/ ~/Loop_Backend/build/libs/
```
- 정상: loop-spring Exited, `before-schedules`의 ID = `old-image-id.txt`, 구버전 jar 복사됨.
- 이 리허설이 끝날 때까지 `docker image prune`·`docker system prune`을 하지 않는다(구버전 이미지가 지워질 수 있다).
- 실패 시: `$DC start spring`.

## 4. R2 백업 + 복구 가능 확인

```bash
bash ~/Loop_Backend/ops/pm-analytics/tools/backup-mysql.sh | tee $R/logs/backup.txt     # "백업 정상"
BK=$(ls -t ~/db-backups/mysql-all-*.sql.gz | head -1); echo "$BK" | tee $R/backup-file.txt
```
복구 가능 확인 - 운영 중인 `loop-mysql`은 건드리지 않고, **네트워크 없는 임시 컨테이너**에 복원해 본다
(임시 컨테이너의 root 비밀번호 `restore-only`는 이 컨테이너 안에서만 쓰이는 일회용이다):
```bash
IMG=$(docker inspect loop-mysql -f '{{.Config.Image}}')
docker run -d --rm --name mig-restore-test --network none --pull never -e MYSQL_ROOT_PASSWORD=restore-only "$IMG"
for i in $(seq 1 90); do docker exec mig-restore-test sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -e "SELECT 1"' >/dev/null 2>&1 && break; sleep 2; done
CHECK="SELECT 'concerts', COUNT(*) FROM \`$APP_DB\`.concerts UNION ALL SELECT 'companion_posts', COUNT(*) FROM \`$APP_DB\`.companion_posts
 UNION ALL SELECT 'performance_days', COUNT(*) FROM \`$APP_DB\`.performance_days UNION ALL SELECT 'concert_showtimes', COUNT(*) FROM \`$APP_DB\`.concert_showtimes
 UNION ALL SELECT 'users', COUNT(*) FROM \`$APP_DB\`.users UNION ALL SELECT 'pm_views', COUNT(*) FROM information_schema.views WHERE table_schema = 'loop_analytics';"
{ gzip -dc "$BK"; echo "FLUSH PRIVILEGES; $CHECK SHOW GRANTS FOR 'pm_reader'@'$PM_HOST';"; } \
  | docker exec -i mig-restore-test sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -B' > $R/logs/restore-test.txt 2>&1
docker rm -f mig-restore-test
echo "$CHECK" | mysqlraw > $R/logs/restore-live.txt 2>&1
head -6 $R/logs/restore-test.txt | diff - $R/logs/restore-live.txt && echo ">>> 백업 복구 확인(건수 일치)"
grep -c GRANT $R/logs/restore-test.txt     # pm_reader 권한도 복원됨(1 이상)
```
- 정상: "백업 정상", 복원 건수 = 운영 건수, PM View 26, pm_reader 권한 있음, `grep '^ERROR' $R/logs/restore-test.txt` 없음.
- 중단: 어느 하나라도 아니면 진행하지 않고 `$DC start spring`(복구할 수 없는 백업으로는 리허설하지 않는다).
- 디스크: `df -h ~`로 여유 확인(복원은 임시 컨테이너의 레이어에 잠시 쓰인다 - 현재 DB 크기 수준).

## 5. R3 기준값 → 검증용 데이터 → 기준값

```bash
rm -f $R/STOP
step 00-real $M/00-precheck.sql ro && counts $R/logs/00-real.txt > $R/snap/00-real.counts \
 && step schema-before $R/snap.sql ro \
 && step pm08-real $R/pm-sql/08-concert-schedules-compare.sql ro
```
- 정상: B1~B6 = 0, 수치가 1.3절 "실제 데이터"와 같음.

검증용 데이터 생성과 **ID 기록**:
```bash
stop_if_blocked && mysqlraw "$APP_DB" < $R/mig-test-data.sql > $R/test-ids.tsv 2>&1; echo "rc=$?"; cat $R/test-ids.tsv
awk -F'\t' 'NF==2 && $2 ~ /^[0-9]+$/ {print $1"="$2}' $R/test-ids.tsv > $R/test-ids.env
[ $(wc -l < $R/test-ids.env) -eq 6 ] && source $R/test-ids.env && echo ">>> ID 기록: CK=$CK CF=$CF CU=$CU P=$P1,$P2,$P3" \
  || block "검증용 데이터 생성 실패 - test-ids.tsv 확인(한 트랜잭션이라 실패했으면 아무것도 남지 않는다)"
cp $R/test-ids.env $R/snap/test-ids.env.bak
step 00-test $M/00-precheck.sql ro && counts $R/logs/00-test.txt | grep -E 'I(1|2|3|4|5|6|7|11) |B[1-6] '
step pm08-test $R/pm-sql/08-concert-schedules-compare.sql ro
```
- 정상: rc=0, ID 6개, 수치가 1.3절 "검증용 데이터 포함"과 같음, BLOCK 0.
- 생성 실패 시: 데이터가 남지 않았는지 `mysqlraw "$APP_DB" -e "SELECT id FROM concerts WHERE title LIKE '[MIG-TEST]%'"` → 없어야 함.
  남았으면 그 ID로 6.5절 정리 → `$DC start spring`.

## 6. R4~R7 이관과 확인

### 6.1 R4 이관 SQL
```bash
step 10 $M/10-schema.sql && step 20 $M/20-data.sql && step 30 $M/30-verify-data.sql \
 && step 40 $M/40-constraints.sql && step 50 $M/50-verify-schema.sql && step 30b $M/30-verify-data.sql
grep -A6 "I4 일정 수" $R/logs/30b.txt       # I4 46, I6 1, I10 56, I11 3
```
관람일 연결(T1)과 FK 보호(T3):
```bash
stop_if_blocked && mysqlroot "$APP_DB" -e "SELECT cp.id, cp.watch_day, cs.show_date FROM companion_posts cp
  JOIN concert_schedules cs ON cs.id = cp.schedule_id WHERE cp.id IN ($P1,$P2,$P3) ORDER BY cp.id;" | tee $R/logs/t1.txt
# 기대: P1 DAY1 2027-03-13 / P2 DAY3 2027-03-15 / P3 DAY2 2027-03-14
S1=$(mysqlraw "$APP_DB" -e "SELECT id FROM concert_schedules WHERE concert_id = $CF ORDER BY show_date LIMIT 1")
echo "START TRANSACTION; DELETE FROM concert_schedules WHERE id = $S1; ROLLBACK;" | mysqlroot "$APP_DB" 2>&1 | tee $R/logs/t3.txt \
  | grep -q 'ERROR 1451' && echo ">>> FK 보호 확인" || block "FK 보호 확인 실패"
mysqlraw "$APP_DB" -e "SELECT COUNT(*) FROM concert_schedules WHERE concert_id = $CF"    # 3 (지워지지 않음)
mysqlraw "$APP_DB" -e "SELECT COUNT(*) FROM concert_schedules WHERE concert_id = $CU"    # 0 (날짜 미정)
```
- 실패 규칙: 10·20·40은 문장마다 바로 반영되므로 중간에 멈추면 **일부만 적용된 상태**다 → 다시 실행하지 말고 7절 L0.
  30·50은 읽기 전용(FAIL이면 그 자리에서 멈추고 L0).

### 6.2 R5 새 이미지 + KOPIS 보정 + 스키마 변화 확인
```bash
stop_if_blocked && step schema-after-sql $R/snap.sql ro \
 && rm ~/Loop_Backend/build/libs/*.jar && cp $R/new-jar/*.jar ~/Loop_Backend/build/libs/ && ls ~/Loop_Backend/build/libs/ \
 && $DC build spring
stop_if_blocked && { $DC run --rm --no-deps -e LOOP_SCHEDULING_ENABLED=false -e LOOP_MIGRATION_KOPIS_SHOWTIMES_ENABLED=true spring \
  > $R/logs/kopis-1.txt 2>&1; rc=$?; grep 'KOPIS 공연 시각 보정' $R/logs/kopis-1.txt; [ $rc -eq 0 ] || block "KOPIS 보정 실패(rc=$rc)"; }
step schema-after-app $R/snap.sql ro && same $R/logs/schema-after-sql.txt $R/logs/schema-after-app.txt "새 코드 기동 전후 스키마(ddl-auto)"
step 60 $M/60-verify-kopis.sql && grep -E 'K[4-6]' $R/logs/60.txt
mysqlroot "$APP_DB" -e "SELECT show_date, start_time FROM concert_schedules WHERE concert_id = $CK ORDER BY show_date;"
# 재실행은 남은 대상만 처리한다
stop_if_blocked && { $DC run --rm --no-deps -e LOOP_SCHEDULING_ENABLED=false -e LOOP_MIGRATION_KOPIS_SHOWTIMES_ENABLED=true spring \
  > $R/logs/kopis-2.txt 2>&1; grep 'KOPIS 공연 시각 보정' $R/logs/kopis-2.txt; }
```
- 정상: 1회차 `Result[concerts=1, filledSchedules=2]`·종료 코드 0, 스키마 같음, 60 PASS(K4 1, K5 2, K6 1),
  C_K = 03-06 17:00 / 03-07 16:00 / 03-08 NULL, 2회차 `concerts=0`.
- 스키마가 다르면: 새 코드의 `ddl-auto: update`가 실제 dev 스키마를 바꾼 것 → diff를 그대로 보고, 7절 L0.

### 6.3 R6 PM View 갱신
```bash
step pm-02a $R/pm-sql/02a-definer-grants.sql && step pm-02 $R/pm-sql/02-views.sql && step pm-03a $R/pm-sql/03a-pm-reader-grants.sql
pmviews    # 28
# definer 권한 확인: SQL SECURITY DEFINER View라 권한이 빠졌으면 여기서 오류가 난다
mysqlraw -e "SELECT COUNT(*) FROM loop_analytics.v_concert_schedules; SELECT COUNT(*) FROM loop_analytics.v_performance_schedules;
             SELECT COUNT(*) FROM loop_analytics.v_concert_showtimes; SELECT COUNT(*) FROM loop_analytics.v_companion_posts;"   # 46 / 56 / 46 / 3
step pm08-after $R/pm-sql/08-concert-schedules-compare.sql ro
diff $R/logs/pm08-test.txt $R/logs/pm08-after.txt
```
- 정상: View 28, 네 건수가 기대와 같고 오류 없음(새 `v_concert_showtimes`는 시각 미정 일정까지 모든 일정을 읽는다).
- 08 diff는 **[A]에 C_K(concert_id = `$CK`) 한 줄이 추가되는 것만** 허용(KOPIS 보정으로 생긴 시각). [B]·[C]와 다른 공연은 같아야 한다.
  그 밖의 차이 → `block "PM 값 다름"` 후 7절 L1.

### 6.4 R7 읽기 확인 (쓰기 없음)
```bash
CK_SQL="CHECKSUM TABLE concerts, concert_schedules, performances, performance_schedules, companion_posts, concert_showtimes, performance_days;"
echo "$CK_SQL" | mysqlroot "$APP_DB" > $R/snap/checksum-before.txt
stop_if_blocked && $DC run -d --rm --no-deps --name loop-spring-check -p 127.0.0.1:18080:8080 -e LOOP_SCHEDULING_ENABLED=false spring
docker ps --format '{{.Names}}\t{{.Ports}}' | grep loop-spring      # loop-spring-check  127.0.0.1:18080->8080/tcp 만
mysqlroot "$APP_DB" -e "SELECT id, title, start_date, end_date FROM concerts WHERE category='FESTIVAL' AND published=1 ORDER BY id LIMIT 3;"
sleep 40
curl -s localhost:18080/api/concerts/<공개 페스티벌 id> | grep -o '"scheduleId":[0-9]*' | head -3
curl -s localhost:18080/api/concerts/<공개 페스티벌 id>/lineup | grep -oE '"scheduleIds?":[^]]*' | head -3
docker stop loop-spring-check
echo "$CK_SQL" | mysqlroot "$APP_DB" > $R/snap/checksum-after.txt
same $R/snap/checksum-before.txt $R/snap/checksum-after.txt "읽기 확인 전후 체크섬"
```
- 정상: `scheduleId` 값이 보이고 체크섬 같음(= 쓰기 없음).
- 검증용 공연은 비공개라 사용자 API에서 404가 정상이다 - 읽기 확인은 실제 공개 페스티벌로 한다.

### 6.5 R8 L1 롤백 + 검증용 데이터 정리 + 구버전 재기동
**순서 고정: PM 96 → 99 → 검증용 데이터 정리 → 원복 비교 → 구버전 이미지·jar → 재기동.**
```bash
rm -f $R/STOP     # (R7까지 정상이었을 때. 실패로 왔다면 7절에서 STOP 내용을 기록한 뒤 지운다)
step pm-96 $R/pm-sql/96-concert-schedules-restore.sql \
 && mysqlraw -e "SELECT COUNT(*) FROM loop_analytics.v_concert_showtimes; SELECT COUNT(*) FROM loop_analytics.v_performance_days;
                 SELECT COUNT(*) FROM loop_analytics.v_companion_posts;" \
 && step 99 $M/99-rollback-before-open.sql
# 96 뒤 옛 View 건수 기대(검증용 데이터 정리 전): 43 / 78 / 3 - 오류가 나면 definer에 옛 권한이 없는 것
mysqlroot "$APP_DB" -e "SELECT id, watch_day FROM companion_posts WHERE id IN ($P1,$P2,$P3) ORDER BY id;"   # DAY1 / DAY3 / DAY2
```
검증용 데이터 정리 - **기록한 ID로만** 지운다. 먼저 읽기 전용으로 대상 확인:
```bash
source $R/test-ids.env
cat > $R/test-preview.sql <<SQL
SELECT id, title, category, published, start_date, end_date FROM concerts WHERE id IN ($CK, $CF, $CU) ORDER BY id;
SELECT id, concert_id, user_id, watch_day, visible FROM companion_posts WHERE id IN ($P1, $P2, $P3) ORDER BY id;
SQL
step test-preview $R/test-preview.sql ro && cat $R/logs/test-preview.txt
# 확인: 공연 3건 모두 제목 [MIG-TEST]·비공개, 동행글 3건 모두 concert_id = CF. 아니면 멈춘다
cat > $R/test-cleanup.sql <<SQL
START TRANSACTION;
DELETE FROM companion_posts WHERE id IN ($P1, $P2, $P3) AND concert_id = $CF;
DELETE FROM concerts WHERE id IN ($CK, $CF, $CU) AND title LIKE '[MIG-TEST]%' AND published = 0;
COMMIT;
SELECT (SELECT COUNT(*) FROM concerts WHERE id IN ($CK, $CF, $CU)) AS left_concerts,
       (SELECT COUNT(*) FROM companion_posts WHERE id IN ($P1, $P2, $P3)) AS left_posts,
       (SELECT COUNT(*) FROM concert_showtimes WHERE concert_id IN ($CK, $CF, $CU)) AS left_showtimes;
SQL
step test-cleanup $R/test-cleanup.sql && tail -4 $R/logs/test-cleanup.txt     # 0 / 0 / 0
```
원복 비교 - 하나라도 다르면 **재기동하지 않는다**:
```bash
step 00-after $M/00-precheck.sql ro && counts $R/logs/00-after.txt > $R/snap/00-after.counts \
 && same $R/snap/00-real.counts $R/snap/00-after.counts "사전 확인 수치(실제 데이터)" \
 && step schema-after $R/snap.sql ro && same $R/logs/schema-before.txt $R/logs/schema-after.txt "스키마" \
 && step pm08-after-rollback $R/pm-sql/08-concert-schedules-compare.sql ro \
 && same $R/logs/pm08-real.txt $R/logs/pm08-after-rollback.txt "PM 분석 값" \
 && grants > $R/snap/grants-after.txt && same $R/snap/grants-real.txt $R/snap/grants-after.txt "PM 권한" \
 && [ "$(pmviews)" = "26" ] && echo ">>> PM View 26"
```
- PM 권한 비교에서 **한 줄 안의 컬럼 나열 순서만** 다르면 같은 권한이다(다른 컬럼·테이블이 있거나 빠지면 다른 것).

구버전 이미지·jar 복원과 재기동:
```bash
stop_if_blocked \
 && docker image tag loop-spring:before-schedules "$(cat $R/old-image-name.txt)" \
 && [ "$(docker image inspect --format '{{.Id}}' "$(cat $R/old-image-name.txt)")" = "$(cat $R/old-image-id.txt)" ] && echo ">>> 이미지 이름이 구버전 ID를 가리킴" \
 && rm ~/Loop_Backend/build/libs/*.jar && cp $R/old-jar/*.jar ~/Loop_Backend/build/libs/ \
 && $DC up -d --no-build spring \
 && [ "$(docker inspect --format '{{.Image}}' loop-spring)" = "$(cat $R/old-image-id.txt)" ] && echo ">>> 실행 중인 컨테이너 = 구버전 이미지 ID"
sleep 40; curl -s -o /dev/null -w '%{http_code}\n' localhost:8080/api/concerts       # 200
curl -s localhost:8080/api/concerts/<공개 페스티벌 id> | grep -c '"scheduleId"'          # 0 (구버전 응답)
```
마무리:
```bash
gh workflow enable deploy-dev.yml -R ManaP0tion/Loop_Backend     # (로컬에서)
gh workflow list -R ManaP0tion/Loop_Backend --all | grep -i dev   # active
```
- 리허설 중 dev에 머지된 커밋이 있었다면 그 커밋은 자동 배포되지 않는다(끈 동안의 push는 실행이 만들어지지 않는다).
  `deploy-dev.yml`은 push로만 실행되므로 다음 dev 머지 때 반영된다 - 그 전에 반영이 필요하면 담당자와 정한다.
- 서버의 `~/mig-rehearsal`은 결과를 전달한 뒤 지운다(`test-ids.env`·로그에 비밀값은 없다). 백업 파일은 반출하지 않는다.

---

## 7. 실패 대응 (STOP이 생겼을 때)

공통: `cat $R/STOP`과 해당 `$R/logs/<단계>.txt`를 기록 → **같은 단계를 다시 실행하지 않는다** → 아래 표대로 되돌린 뒤 원인을 본다.
되돌리는 동안 새 코드·확인용 컨테이너를 띄우지 않는다. 표의 작업을 할 때는 `rm -f $R/STOP` 후 한 줄씩 실행한다.

| 어디서 멈췄나 | 상태 | 되돌리기 (순서대로) |
|---|---|---|
| R0~R2 | DB 변경 없음 | `$DC start spring` (R1 전이면 할 것 없음) → 워크플로 enable |
| R3 검증용 데이터 생성 | 생성 안 됨 또는 전부 생성 | 남은 `[MIG-TEST]` 확인 → 있으면 6.5절 정리 → `$DC start spring` |
| R4(10·20·30·40·50) | 일부 적용 가능 | `step 99 ...` → 6.5절 **정리** → `00-after`·`schema-after` 비교 → `$DC start spring`(이미지 안 바꿈) |
| R5 | 새 이미지 빌드됨 | 6.5절 전체(96은 R6 전이면 생략해도 된다 - 해도 무해) |
| R6·R7 | PM 갱신됨 | 6.5절 전체 |
| R8 비교가 다름 | 구조 또는 데이터가 기준과 다름 | **재기동하지 않는다.** diff를 보고 → 원인 판단 → 필요하면 아래 백업 복구 |

### 최후 수단: 백업 복구 (앱이 멈춘 상태에서만)
R2 백업 시점 = 이관 전·검증용 데이터 전. 그 뒤의 dev 쓰기(앱이 멈춰 있었으므로 없어야 함)는 사라진다. 계정·권한도 백업 시점으로 돌아간다.
```bash
$DC stop spring; docker ps -a --format '{{.Names}}\t{{.Status}}' | grep loop-spring-check    # 확인용 컨테이너도 없어야
gzip -dc "$(cat $R/backup-file.txt)" | docker exec -i loop-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot' > $R/logs/restore.txt 2>&1; echo "rc=$?"
mysqlroot -e "FLUSH PRIVILEGES;"
step 00-restored $M/00-precheck.sql ro && counts $R/logs/00-restored.txt > $R/snap/00-restored.counts \
 && same $R/snap/00-real.counts $R/snap/00-restored.counts "복구 후 수치" \
 && step schema-restored $R/snap.sql ro && same $R/logs/schema-before.txt $R/logs/schema-restored.txt "복구 후 스키마"
# 이후 6.5절 '구버전 이미지·jar 복원과 재기동'
```
(R2에서 임시 컨테이너로 같은 백업이 복원되는 것을 미리 확인했다. 운영 DB 복원은 전체 데이터베이스를 다시 쓰므로 실행 전 담당자 확인.)

## 8. 결과 전달

- `~/mig-rehearsal/logs/`, `~/mig-rehearsal/snap/` 전체(사용자 개인정보 없음: 공연 id·제목, 동행글 id·관람일, 스키마, 건수, 권한 목록).
- 특히: `kopis-1.txt`·`kopis-2.txt`의 보정 결과 줄, `schema-after-sql`↔`schema-after-app` 비교, `pm08-test`↔`pm08-after` diff,
  R8의 비교 결과 5개, `restore-test.txt`, 실패가 있었다면 `STOP` 내용과 그 단계 로그.
- 백업 파일(`~/db-backups/...`)은 전달하지 않는다.
