# MySQL 통합 테스트 (Testcontainers)

FK 제약, 삭제 연쇄, 동시성처럼 H2로는 확인할 수 없는 동작을 운영과 같은 MySQL 8.0에서 검증한다.

## 실행

```bash
./gradlew mysqlTest      # @Tag("mysql") 테스트만, MySQL 8.0 컨테이너를 띄워서 실행
./gradlew test           # 기존 H2 테스트. mysql 태그는 빠지므로 Docker 없이 돈다
```

## 필요한 환경

- Docker가 실행 중이어야 한다(Docker Desktop 등).
- 처음 실행할 때 이미지 두 개를 받는다: `mysql:8.0`, `testcontainers/ryuk`(테스트가 끝난 컨테이너를 치우는 보조 컨테이너).
- 이미지 받기가 `401 unauthorized`로 실패하면 Docker Hub 로그인 정보가 잘못 저장된 것이다.
  `docker logout`(익명으로 받기) 또는 `docker login`으로 고친다.
- 임시로 ryuk 없이 돌리려면 `TESTCONTAINERS_RYUK_DISABLED=true ./gradlew mysqlTest`.
  이때는 테스트가 비정상 종료되면 컨테이너가 남을 수 있으니 `docker ps -a --filter label=org.testcontainers=true`로 확인한다.

## 테스트 작성

- `support.MySqlJpaTestSupport`를 상속한다. 컨테이너는 JVM당 한 번 뜨고 모든 테스트 클래스가 같이 쓴다.
- 스키마는 엔티티로 만든다(`ddl-auto=create`). 운영 DB의 실제 스키마(수동 SQL로 만든 제약 등)와는 다를 수 있다.
- MySQL은 DDL(`CREATE TABLE` 등)에서 바로 커밋하므로, DDL을 쓰는 테스트는
  `@Transactional(propagation = NOT_SUPPORTED)`로 트랜잭션 없이 돌리고 데이터를 직접 정리한다.
