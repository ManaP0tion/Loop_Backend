package com.loop.loop_backend.support;

import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.MySQLContainer;

/**
 * 운영과 같은 MySQL 8.0에서 돌려야 하는 JPA 테스트의 바탕(FK 동작, 삭제 연쇄, 동시성).
 * H2는 FK·연쇄 삭제·락 동작이 MySQL(InnoDB)과 달라 이런 검증을 대신할 수 없다.
 *
 * 실행: ./gradlew mysqlTest (Docker 필요, 같은 폴더 README.md). 기본 ./gradlew test에서는 @Tag("mysql")로 빠진다.
 * 컨테이너는 JVM당 한 번 띄워 모든 테스트 클래스가 같이 쓴다. 스키마는 엔티티로 만든다(create - 컨테이너가 JVM과 함께 버려져서 지울 필요가 없다).
 * application.yaml이 H2 드라이버·방언을 고정하고 있어 여기서 MySQL로 덮어쓴다.
 */
@Tag("mysql")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create"
})
public abstract class MySqlJpaTestSupport {

    @ServiceConnection
    public static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0");

    static {
        MYSQL.start();
    }
}
