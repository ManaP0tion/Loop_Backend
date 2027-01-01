package com.loop.loop_backend.support;

import org.hibernate.resource.jdbc.spi.StatementInspector;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Hibernate가 실제로 실행하는 SQL을 모은다(여러 스레드의 트랜잭션을 함께 본다).
 * 쓰려면 테스트에 spring.jpa.properties.hibernate.session_factory.statement_inspector=이 클래스를 준다.
 */
public class SqlRecorder implements StatementInspector {

    private static final Queue<String> STATEMENTS = new ConcurrentLinkedQueue<>();

    @Override
    public String inspect(String sql) {
        STATEMENTS.add(sql);
        return sql;
    }

    public static void clear() {
        STATEMENTS.clear();
    }

    /** 지금까지 실행된 문장 중 prefix로 시작하는 것(대소문자 무시). */
    public static List<String> startingWith(String prefix) {
        return STATEMENTS.stream().filter(s -> s.toLowerCase().startsWith(prefix.toLowerCase())).toList();
    }
}
