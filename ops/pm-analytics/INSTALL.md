# PM 분석용 DB 접근 환경 - 설치·검증·롤백

PM이 DBeaver로 **운영 MySQL의 분석용 View만** 읽을 수 있게 한다. 원본 테이블, 개인정보, 인증 정보, 채팅 본문, 자유 입력 텍스트는 볼 수 없다.

```
PM PC (DBeaver)
  └─ SSH :22  (보안그룹: PM IP만 / 계정 pm-analyst: 키는 /etc/ssh/authorized_keys.d/ (root 관리), IP 제한,
  │           MaxSessions 0 → 셸·명령·SFTP 불가, 127.0.0.1:13306 포워딩만)
      └─ EC2 127.0.0.1:13306   (docker-compose.yml mysql ports, 외부 미개방)
          └─ loop-mysql:3306
              └─ pm_reader@<게이트웨이 IP>  → View 26개에만 개별 SELECT
                  └─ View (DEFINER=analytics_definer, 잠긴 계정, View가 쓰는 원본 컬럼만 컬럼 단위 SELECT)
                      └─ 가명 salt: loop_analytics_private.pseudo_salt(id, salt) (PM 권한 없음)
```

**이미 이전 버전(스키마·DB 전체 권한, 홈 디렉터리 키 파일)으로 설치된 환경은 [9절 마이그레이션](#9-기존-설치-환경-마이그레이션-최소-권한--ssh-보강)을 따른다.**

View 컬럼과 JOIN 관계는 [VIEWS.md](VIEWS.md)에 있다.

---

## 1. 서비스 영향 요약

| 단계 | 서비스 영향 | 비고 |
|---|---|---|
| 사전 점검·백업 | 없음 | mysqldump `--single-transaction`이라 잠금 없음. 백업하는 동안 디스크 I/O가 늘어남 |
| **MySQL 재생성 (포트 바인딩)** | ⚠️ **DB 약 10~30초 중단** | 그동안 API가 500을 내고 채팅 메시지 저장이 실패함. **Spring은 재시작하지 않고**, Hikari가 연결을 자동으로 다시 맺음 |
| SQL 01~03a (스키마, View, 계정, 권한) | 없음 | 원본 테이블을 잠그지 않음 |
| 권한 마이그레이션 (9절) | 없음 | GRANT/REVOKE만. MySQL 재시작·재생성 없음. 접속 중인 PM 세션은 다음 쿼리부터 새 권한 적용 |
| SSH 계정과 sshd reload | 없음 | reload해도 기존 접속은 유지됨 |
| 보안그룹 22번에 PM IP 추가 | 없음 | 규칙 추가만 |
| 운영 중 (설치 후) | PM 쿼리 부하 | 아래 7절 운영 수칙 참고. **배포 중에는 분석을 자제** |

**재생성 시간대:** 아래 스케줄러 시각을 피한다.
- 매일 03:30, 04:00, 09:00(KOPIS 수집), 10:10
- 새 공연 알림: 10분마다(:00, :10, :20 …). 정각 직후는 피한다.

---

## 2. 배포 구조 때문에 정한 적용 순서

dev(dev 머지 시 자동 배포)와 prod(main 머지 시 배포)는 모두 `git pull`을 한 뒤 `docker compose ... up -d --build`를 실행한다.
`docker-compose.yml`의 mysql 설정이 바뀐 채로 배포되면, **Spring을 빌드하는 동안 MySQL도 함께 재생성된다.** prod는 spring이 mysql 상태를 기다리지 않아서(`depends_on` 없음) 기동이 실패하고 재시작을 반복할 수 있다.

그래서 순서를 이렇게 정한다.

1. **머지 전에** 서버에서 같은 compose 내용으로 mysql만 미리 재생성한다 (`--no-deps --pull never`).
2. 그다음 머지해서 배포를 돌린다. 이때 mysql 설정 해시가 이미 같으므로 **mysql은 재생성되지 않고 Spring만 평소처럼 배포된다.**
3. ⚠️ **1과 2 사이에 다른 배포가 끼면 안 된다.**
   - 포트 설정이 없는 예전 compose로 배포되면 mysql이 한 번 더 재생성되고 포트도 사라진다.
   - dev는 미리 재생성하기 직전에 팀에 "dev 머지 잠시 중지"를 공지하고, 재생성이 끝나면 바로 이 PR을 머지한다.
   - prod는 미리 재생성한 당일에 main 머지까지 마친다.

| 환경 | 단계 |
|---|---|
| dev | ① PR(→dev) 생성, 머지하지 않음 → ② dev 서버에서 PR 내용으로 점검, 백업, mysql 재생성, 검증 → ③ PR 머지(자동 배포) → ④ mysql이 재생성되지 않았는지 확인 → ⑤ SQL, SSH 설치와 PM 검증 → ⑥ **결과 공유** |
| prod | ⑦ 결과 승인 → ⑧ prod 서버에서 `upstream/dev` 내용으로 점검, 백업, mysql 재생성, 검증 → ⑨ dev→main PR 머지(배포) → ⑩ 재생성되지 않았는지 확인 → ⑪ SQL, SSH 설치와 PM 검증 |

---

## 3. 서버에 파일 가져오기 (작업 트리를 건드리지 않음)

`~/Loop_Backend` 작업 트리를 바꾸면 자동 배포의 `git pull`이 충돌하므로, 별도 폴더(`~/pm-stage`)에 풀어 쓴다.

```bash
cd ~/Loop_Backend
# dev: 머지 전 PR 내용
git fetch upstream pull/<PR번호>/head:pm-analytics-pr
REF=pm-analytics-pr
# prod: dev에 머지된 뒤
# git fetch upstream && REF=upstream/dev

rm -rf ~/pm-stage && mkdir -p ~/pm-stage
git archive "$REF" docker-compose.yml ops/pm-analytics | tar -x -C ~/pm-stage
cd ~/pm-stage && ls ops/pm-analytics
```

`APP_DB`에는 서버 `.env`의 `MYSQL_DATABASE` **값만** 확인해서 넣는다. `.env` 전체를 출력하지 않는다.
```bash
export APP_DB=<앱 DB 이름>
```

---

## 4. 설치 절차 (dev에서 먼저, prod도 같음)

### 4-1. 사전 점검 (읽기 전용)
```bash
cd ~/pm-stage
bash ops/pm-analytics/precheck/00-precheck.sh 2>&1 | tee ~/precheck-$(date +%Y%m%d-%H%M).txt
bash ops/pm-analytics/tools/mysql-root.sh "$APP_DB" < ops/pm-analytics/precheck/00-precheck.sql | tee -a ~/precheck-*.txt
```
아래 중 하나라도 해당하면 **진행을 멈추고 결과를 공유한다.**
- 이미지 `RESULT: DIFFERENT`: 실행 중인 컨테이너와 로컬 `mysql:8.0` 태그가 다른 이미지다. 재생성하면 MySQL 버전이 바뀐다.
- `/var/lib/mysql`이 named volume이 아니다.
- `compose up --pull` 또는 `--wait`를 지원하지 않는다.
- 13306 포트를 이미 다른 프로세스가 쓰고 있다.
- MySQL 버전이 8.0.19 미만이다 (RANDOM PASSWORD, FAILED_LOGIN_ATTEMPTS를 쓸 수 없음).
- `loop_analytics`, `pm_reader`, `analytics_definer`가 이미 있다.
- 00-precheck.sql 3번 결과에 VIEWS.md의 원본 컬럼이 없다.

### 4-2. 백업 (서비스 중단 없음)
```bash
bash ops/pm-analytics/tools/backup-mysql.sh      # ~/db-backups/mysql-all-<시각>.sql.gz, "백업 정상" 확인
```

### 4-3. MySQL 재생성 ⚠️ 10~30초 중단
```bash
bash ops/pm-analytics/tools/recreate-mysql.sh dev ~/pm-stage/docker-compose.yml     # prod면 prod
```
스크립트가 하는 일:
- 확인: 이미지 ID 동일 여부, named volume 여부, compose 프로젝트 이름, diff(**mysql `ports` 3줄만 추가돼 있어야 함**)
- `yes`를 입력하면 실행: `docker compose -p <기존 프로젝트> --project-directory ~/Loop_Backend -f ~/pm-stage/docker-compose.yml -f docker-compose.<env>.yml --profile prod up -d --no-deps --pull never --wait mysql`
- 결과 출력: 걸린 시간, 이미지와 볼륨이 같은지, 포트, Spring 재시작 횟수 변화(그대로여야 함)

prod에서는 diff에 mysql 외의 변경(예: dev에만 있는 spring 환경변수)이 보일 수 있다. `--no-deps mysql`이라 **mysql만** 바뀌지만, **mysql 블록의 변경이 ports뿐인지**는 꼭 확인한다.

### 4-4. 복구 확인
```bash
bash ops/pm-analytics/tools/smoke-check.sh https://dev-api.loop.io.kr       # prod: 운영 API 주소
```
- `RESULT: PASS`가 나와야 한다. DB 연결 관련 로그는 재생성한 시각에만 있고 그 뒤로 없어야 한다.
- 앱에서 직접도 확인한다: 로그인, 채팅 메시지 1건 전송, 마이페이지 조회.

### 4-5. 포트가 외부에 열리지 않았는지 확인
```bash
# 서버에서: 127.0.0.1에만 열려 있어야 함 (0.0.0.0 이나 :::13306 이면 즉시 롤백 R-3)
ss -ltnp | grep 13306
sudo iptables -t nat -S DOCKER | grep 13306          # -d 127.0.0.1 조건이 있어야 함
docker port loop-mysql                               # 3306/tcp -> 127.0.0.1:13306
```
```bash
# 서버 밖(내 PC)에서: 둘 다 연결 실패(timeout 또는 refused)여야 함
nc -vz -w 5 <서버 공인 IP> 13306
nc -vz -w 5 <서버 공인 IP> 3306
```
Docker Engine이 28 미만이면, 같은 서브넷의 다른 호스트가 localhost 바인딩 포트에 직접 접근할 수 있는 알려진 문제가 있다. AWS VPC는 출발지·목적지 확인 기능 때문에 실제로 악용될 가능성이 낮다. 그래도 점검 결과의 엔진 버전을 기록하고, 업그레이드는 별도로 검토한다.

### 4-6. MySQL이 보는 출발지 IP 확인
```bash
bash ops/pm-analytics/tools/check-source-ip.sh
```
결과의 `source_ip`(보통 브리지 게이트웨이, 예: `172.18.0.1`)를 `PM_HOST`로 쓴다. **dev와 prod는 값이 다를 수 있으니 각각 확인한다.**
```bash
export PM_HOST=<source_ip>
```

### 4-7. 머지와 배포, 재생성되지 않았는지 확인
- dev: PR을 머지한다(자동 배포). prod: dev→main PR을 머지한다.
- 배포가 끝나면 아래를 확인한다.
```bash
docker inspect loop-mysql -f 'started={{.State.StartedAt}}'   # 4-3 시각 그대로여야 함 (바뀌었으면 배포가 재생성한 것)
docker port loop-mysql
cd ~/Loop_Backend && git status --short                        # 깨끗해야 함
```

### 4-8. 분석 스키마, View, 계정 (서비스 영향 없음)
```bash
cd ~/pm-stage
APP_DB="$APP_DB" PM_HOST="$PM_HOST" bash ops/pm-analytics/sql/render.sh      # → ~/pm-analytics-sql/
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/01-schemas-and-definer.sql
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/02-views.sql            # 마지막에 View 26개 목록
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/02a-definer-grants.sql   # definer: View가 쓰는 컬럼만
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/03-pm-reader.sql         # PM 계정 생성 (비밀번호 출력)
bash ops/pm-analytics/tools/mysql-root.sh < ~/pm-analytics-sql/03a-pm-reader-grants.sql # PM: View 26개 개별 SELECT (마지막 26)
APP_DB="$APP_DB" PM_HOST="$PM_HOST" bash ops/pm-analytics/tools/verify-least-privilege.sh   # RESULT: PASS
```
- 신규 설치에서는 넓은 권한(스키마·DB 전체)을 처음부터 주지 않는다. `05`, `95`는 9절 마이그레이션 전용이다.
- 01 실행 중 `analytics_definer`의 무작위 비밀번호가 출력된다. 저장하지 않고 무시한다(잠긴 계정).
- **03 실행 결과의 `generated password`가 PM 비밀번호다. 다시 볼 수 없으니** 바로 비밀번호 관리 도구에 저장하고, PM에게는 1:1 비밀 공유로 전달한다.
- 02에서 오류가 나면(`Unknown column` 등) 실제 스키마와 다르다는 뜻이다. 오류가 난 지점에서 멈추므로(그 뒤 View는 만들어지지 않음) 오류 내용을 공유한다. 고친 뒤 02를 다시 실행하면 된다(CREATE OR REPLACE).

### 4-9. PM SSH 계정
```bash
# PM 공개키 파일(.pub)을 서버에 올린 뒤
sudo bash ~/pm-stage/ops/pm-analytics/ssh/setup-pm-ssh.sh ~/pm_key.pub <PM 공인 IP>
sudo bash ~/pm-stage/ops/pm-analytics/ssh/verify-pm-ssh-server.sh <PM 공인 IP>      # RESULT: PASS
rm ~/pm_key.pub                                                                    # 키는 /etc/ssh/authorized_keys.d/pm-analyst 에 들어갔다
```
- 키 파일은 **`/etc/ssh/authorized_keys.d/pm-analyst`** (root:root 644)이다. 홈 디렉터리의 `~/.ssh/authorized_keys`는 읽지 않고, 스크립트가 남아 있던 것을 지운다.
- `MaxSessions 0`: 셸, 원격 명령, SFTP 같은 세션은 모두 거부하고 **포워딩만** 허용한다.
- 실행하는 동안 **지금 쓰고 있는 SSH 세션을 닫지 않는다.** 새 터미널로 기존 관리자 계정이 접속되는지도 확인한다.
- AWS 콘솔 → EC2 → 해당 인스턴스의 보안그룹 → 인바운드 → SSH(22)에 `<PM 공인 IP>/32`를 추가한다. 설명은 `PM analytics tunnel`로 쓴다. 3306과 13306은 추가하지 않는다.

### 4-10. 접근 검증
**서버에서 PM 계정 권한 확인** (SSH 전 단계, 같은 경로):
```bash
docker run --rm -it --pull never --network host mysql:8.0 \
  mysql -h 127.0.0.1 -P 13306 -u pm_reader -p --protocol=TCP
```
접속되면 `~/pm-analytics-sql/04-verify-as-pm.sql`의 쿼리를 하나씩 실행한다. [허용] 항목은 결과가 나와야 하고, [거부] 항목은 권한 오류가 나야 한다. 원본 테이블 거부 확인은 `SELECT email FROM <앱DB>.users LIMIT 1;`로 한다.

**PM과 함께 확인:**
| 항목 | 기대 결과 |
|---|---|
| DBeaver 접속 (8절 설정) | 성공. 스키마는 `loop_analytics`(+ MySQL 기본 `information_schema`, `performance_schema`)만 보임 |
| `verify-pm-ssh-client.sh` (PM PC에서 실행, 아래) | RESULT: PASS - 13306 터널 허용, 다른 포트 포워딩·셸·원격 명령·SFTP 거부 |
| 다른 IP(휴대폰 핫스팟)에서 접속 | 거부 (보안그룹 + `from=`) |
| `SELECT * FROM <앱DB>.users` | 권한 오류 |
| `CREATE TABLE loop_analytics.t(id int)` / `INSERT` / `UPDATE` | 권한 오류 |
| `SELECT * FROM loop_analytics_private.pseudo_salt` | 권한 오류 |

**PM PC에서 SSH 검증** (PM의 허용 IP에서, PM 개인키로. macOS·Linux 터미널 또는 Windows WSL):
```bash
bash verify-pm-ssh-client.sh <서버 주소> ~/.ssh/<PM 개인키>
```
| 검사 | 기대 |
|---|---|
| 127.0.0.1:13306 포워딩 | MySQL 응답 수신 (PASS) |
| 127.0.0.1:22 등 다른 목적지 포워딩 | 아무것도 받지 못함 (PASS) |
| `ssh pm-analyst@서버 true` / 셸 접속 | 거부 (PASS) |
| `sftp pm-analyst@서버` | 거부 (PASS) |

---

## 5. 결과 공유 양식 (dev 완료 후 → prod 진행 전)

```
[dev] PM 분석 환경 적용 결과
- Docker Engine / Compose: x / x        - MySQL: 8.0.xx
- 이미지 ID 비교: SAME                    - 데이터 볼륨: <name> → /var/lib/mysql (재생성 전후 동일)
- 백업: ~/db-backups/mysql-all-xxxx.sql.gz (xx MB, 정상)
- MySQL 재생성: xx초, health=healthy, spring 재시작 횟수 변화 없음
- smoke-check: PASS (DB 연결 로그: 재생성 시각에만 n건)
- 포트: 127.0.0.1:13306만 / 외부 nc 13306·3306 실패
- 출발지 IP: 172.xx.0.1  → pm_reader@172.xx.0.1
- 배포 후 mysql StartedAt 변화 없음: Y
- View 26개 생성: Y (오류: 없음)
- verify-least-privilege.sh: PASS (pm View 권한 26, definer 컬럼 권한 n개)
- 권한 검증 [허용] n/n, [거부] n/n
- verify-pm-ssh-server.sh: PASS / verify-pm-ssh-client.sh: PASS
- PM DBeaver 접속: Y / 다른 IP 거부: Y
- 특이사항:
```

---

## 6. 롤백

| 단계 | 내용 | 서비스 영향 |
|---|---|---|
| **R-1 PM 접근 차단** | `bash mysql-root.sh < ~/pm-analytics-sql/99-rollback.sql`(1단계: pm_reader 삭제) → `sudo bash ssh/rollback-pm-ssh.sh`(키·설정·계정 삭제) → 보안그룹에서 PM IP 규칙 삭제 | 없음 |
| R-1' 권한 마이그레이션 되돌리기 | `bash mysql-root.sh < ~/pm-analytics-sql/95-restore-broad-grants.sql` (넓은 권한 복구. 마이그레이션 스크립트가 검증 실패 시 자동 실행) | 없음 |
| R-2 View 제거 | 99-rollback.sql의 2단계 주석을 풀고 실행 (`DROP DATABASE loop_analytics`) | 없음 |
| R-2' 완전 제거 | 3단계 주석을 풀고 실행 (salt와 definer 삭제). **다시 설치하면 가명 키가 모두 바뀐다** | 없음 |
| **R-3 재생성 직후 문제** (기동 실패, 외부 노출, smoke 실패) | 머지 전이므로 저장소 파일은 예전 설정 그대로다. `bash recreate-mysql.sh <env> ~/Loop_Backend/docker-compose.yml`로 포트 없는 설정으로 되돌린다 | ⚠️ 10~30초 |
| R-4 머지 후 포트 바인딩 제거 | ports를 지우는 revert PR을 만든다 → 4-3과 같은 방식으로 revert 내용을 미리 재생성한다 → 머지 | ⚠️ 10~30초 |
| R-5 MySQL이 기동하지 않음 (데이터 문제, 매우 드묾) | `docker logs loop-mysql`을 확인하고 공유한다. **볼륨을 지우지 않는다.** 마지막 수단으로 백업에서 복구: 새 볼륨으로 mysql을 띄운 뒤 `gzip -dc <백업> \| bash tools/mysql-root.sh` | 복구 시간만큼 |

R-1까지만 해도 PM 접근은 완전히 차단된다. `127.0.0.1` 바인딩은 남아 있어도 외부에서 접근할 수 없다.

---

## 7. 운영 수칙

- **배포 시간에는 분석 쿼리를 멈춘다.** 오래 걸리는 SELECT가 테이블 메타데이터 잠금을 잡고 있으면, 배포 때 `ddl-auto: update`의 `ALTER TABLE`이 기다리게 되고 그 뒤로 서비스 요청까지 막힐 수 있다.
  - 배포 전 확인: `SELECT id, time, LEFT(info, 60) FROM information_schema.PROCESSLIST WHERE user = 'pm_reader';`
  - 필요하면 `KILL <id>`
- PM 연결은 최대 3개(`MAX_USER_CONNECTIONS 3`)다. DBeaver의 쿼리 시간 제한은 60초로 둔다.
- **PM의 IP가 바뀌면** 두 곳을 고친다: `sudo bash ssh/setup-pm-ssh.sh <공개키> <새 IP>`(키 파일의 `from=` 갱신)와 보안그룹 규칙.
- **키 교체나 회수:** `setup-pm-ssh.sh`를 새 키로 다시 실행하면 `/etc/ssh/authorized_keys.d/pm-analyst`가 덮어써진다. 회수는 R-1이다.
- **View를 추가·수정할 때는 권한 파일도 함께 고친다.** 원본 컬럼 권한은 `02a-definer-grants.sql`, PM 권한은 `03a-pm-reader-grants.sql`에 추가한다. 빠지면 그 View 조회가 오류 1356으로 실패한다(데이터가 새지는 않음). 적용 후 `verify-least-privilege.sh`로 확인하고, View 수가 바뀌었으면 스크립트의 `EXPECTED_VIEWS`도 고친다.
- **비밀번호 교체:** `ALTER USER 'pm_reader'@'<PM_HOST>' IDENTIFIED BY RANDOM PASSWORD;`
- **salt는 바꾸지 않는다.** `--all-databases` 백업에 `loop_analytics_private`도 포함되니, DB를 복구해도 가명 키가 유지된다.
- **엔티티 컬럼이 바뀌면 View도 고친다.** `ddl-auto: update`는 컬럼 이름이 바뀌면 새 컬럼을 추가하고 예전 컬럼을 남긴다. 그러면 View가 오류 없이 **예전 컬럼을 계속 읽을 수 있다.** 엔티티 PR에서 VIEWS.md의 원본 컬럼을 함께 확인한다.
- 민감한 컬럼을 새로 추가하는 엔티티 변경은 View에 자동으로 노출되지 않는다(`SELECT *`를 쓰지 않음). 분석에 필요해지면 검토한 뒤 View에 추가한다.

---

## 8. DBeaver 설정 (PM용)

1. 새 연결 → **MySQL**
2. **SSH 탭**: `Use SSH Tunnel` 체크
   - Host: `<서버 공인 IP 또는 도메인>` / Port: `22` / User: `pm-analyst`
   - Authentication: **Public Key** / Private key: 본인 개인키 파일 (passphrase가 있으면 입력)
3. **Main 탭**
   - Server Host: `127.0.0.1` / Port: `13306` (서버 쪽 기준 주소)
   - Database: `loop_analytics`
   - Username: `pm_reader` / Password: 전달받은 비밀번호
4. **Driver properties**: 접속할 때 `Public Key Retrieval is not allowed` 오류가 나면 `allowPublicKeyRetrieval = true`를 추가한다.
5. **연결 설정 → General**: `Read-only connection` 체크
6. 연결 테스트 → `v_users`, `v_concerts` 등 26개 View가 보이면 완료

---

## 9. 기존 설치 환경 마이그레이션 (최소 권한 + SSH 보강)

이전 버전(#241)으로 이미 설치된 dev(이후 prod)에 이어서 적용한다. **MySQL 재생성·재시작 없음, docker-compose.yml 변경 없음, 서비스 영향 없음.**
계정·비밀번호·View·가명 salt는 그대로 유지된다(가명 키 값도 바뀌지 않는다).

| 항목 | 이전 | 이후 |
|---|---|---|
| pm_reader | `SELECT ON loop_analytics.*` | View 26개 개별 `SELECT` |
| analytics_definer | `SELECT ON <앱DB>.*`, `SELECT ON loop_analytics_private.*` | View가 쓰는 원본 컬럼만 컬럼 단위 `SELECT` (+ `pseudo_salt(id, salt)`) |
| SSH 키 파일 | `/home/pm-analyst/.ssh/authorized_keys` | `/etc/ssh/authorized_keys.d/pm-analyst` (root 관리) |
| SSH 세션 | `MaxSessions 4` | `MaxSessions 0` (셸·명령·SFTP 거부, 포워딩만) |
| IP 제한·PermitOpen | 유지 | 유지 |

### 9-1. 파일 준비
```bash
cd ~/Loop_Backend
git fetch upstream pull/<PR번호>/head:pm-analytics-hardening   # 머지 후라면: git fetch upstream && REF=upstream/dev
rm -rf ~/pm-stage && mkdir -p ~/pm-stage
git archive pm-analytics-hardening ops/pm-analytics | tar -x -C ~/pm-stage
cd ~/pm-stage
export APP_DB=<앱 DB 이름> PM_HOST=<기존 pm_reader 호스트 IP>
# PM_HOST 확인: bash ops/pm-analytics/tools/mysql-root.sh <<< "SELECT host FROM mysql.user WHERE user='pm_reader';"
APP_DB="$APP_DB" PM_HOST="$PM_HOST" bash ops/pm-analytics/sql/render.sh
```

### 9-2. MySQL 권한 마이그레이션 (좁은 권한 부여 → 확인 → 넓은 권한 회수 → 검증)
```bash
APP_DB="$APP_DB" PM_HOST="$PM_HOST" bash ops/pm-analytics/tools/migrate-least-privilege.sh
```
스크립트 동작:
1. `02a`(definer 컬럼 권한), `03a`(PM View 26개 권한)를 **먼저** 부여한다.
2. 부여 수를 확인한다(PM 26개, View 26개, definer 컬럼 권한 > 0). 부족하면 **회수하지 않고 멈춘다.**
3. `05`로 넓은 권한을 회수한다.
4. `verify-least-privilege.sh`로 검증한다: 권한 구성과, View 26개를 `SELECT * LIMIT 1`로 실제 조회.
5. **검증이 실패하면 `95`로 넓은 권한을 자동 복구**하고 종료 코드 1을 낸다. PM은 계속 쓸 수 있다.

`마이그레이션 완료`와 `RESULT: PASS`가 나오면 끝이다. 이어서 PM 계정으로 `04-verify-as-pm.sql`의 [허용]/[거부] 항목을 다시 확인한다(4-10).

### 9-3. SSH 마이그레이션 (키 파일 이동 + MaxSessions 0)
```bash
sudo bash ops/pm-analytics/ssh/setup-pm-ssh.sh --migrate             # 홈의 키 줄(IP 제한·permitopen 포함)을 그대로 옮김
sudo bash ops/pm-analytics/ssh/verify-pm-ssh-server.sh <PM 공인 IP>   # RESULT: PASS
```
- 순서: 새 키 파일 작성 → 설정 교체 → `sshd -t` → reload → 적용값 확인 → **그다음에** 홈의 옛 키 파일 삭제. 문법 검사가 실패하면 이전 설정으로 되돌리고 멈춘다.
- 키 줄에 `restrict`, `port-forwarding`, `permitopen="127.0.0.1:13306"`, `from=`이 모두 있는지 확인하고, 하나라도 없으면 멈춘다.
- **기존 관리자 SSH 세션을 열어 둔 채** 진행하고, 새 터미널로 관리자 접속이 되는지 확인한다(`verify-pm-ssh-server.sh`도 다른 사용자 설정에 번지지 않았는지 검사한다).
- 이미 연결된 PM 터널은 끊기지 않는다. 새 설정은 다음 접속부터 적용된다.

### 9-4. PM 쪽 확인
- PM PC에서 `verify-pm-ssh-client.sh` → RESULT: PASS
- DBeaver 재접속 → View 26개 조회. DBeaver는 터널에 포워딩만 쓰므로 `MaxSessions 0`에서도 동작해야 한다. **접속이 안 되면** DBeaver 오류를 공유하고, 임시로 `90-pm-analyst.conf`의 `MaxSessions`를 원래 값(4)으로 되돌려 `setup-pm-ssh.sh --migrate`를 다시 실행한다.

### 9-5. 결과 공유
```
[dev] PM 분석 환경 보안 보강 결과
- migrate-least-privilege.sh: 마이그레이션 완료 / RESULT: PASS (definer 컬럼 권한 n개)
- 기존 비밀번호로 PM 접속: Y / 가명 키 변화 없음: Y (마이그레이션 전후 v_users 몇 행 비교)
- 04-verify-as-pm.sql [허용] n/n, [거부] n/n
- setup-pm-ssh.sh --migrate: 완료 / verify-pm-ssh-server.sh: PASS
- verify-pm-ssh-client.sh (PM PC): PASS / DBeaver 접속: Y
- smoke-check: PASS
- 특이사항:
```

