package com.loop.loop_backend.common.exception;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Locale;

/**
 * DB 제약 위반(DataIntegrityViolationException)이 어느 제약 때문인지 이름으로 가린다.
 * 같은 저장에서 유니크 위반(중복 작성)과 FK 위반(참조하던 일정이 그사이 지워짐)이 둘 다 날 수 있어,
 * 예외 종류만으로는 어떤 409·400을 돌려줄지 정할 수 없다.
 * Hibernate가 뽑은 제약 이름을 먼저 보고, 없으면 DB 메시지에서 찾는다(MySQL·H2 모두 메시지에 제약 이름이 들어간다).
 */
public final class ConstraintViolations {

    private ConstraintViolations() {
    }

    public static boolean violated(DataIntegrityViolationException e, String constraintName) {
        String name = constraintName.toLowerCase(Locale.ROOT);
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve && cve.getConstraintName() != null
                    && cve.getConstraintName().toLowerCase(Locale.ROOT).contains(name)) {
                return true;
            }
            if (t.getMessage() != null && t.getMessage().toLowerCase(Locale.ROOT).contains(name)) {
                return true;
            }
            if (t.getCause() == t) break;
        }
        return false;
    }
}
