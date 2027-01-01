package com.loop.loop_backend.CompanionPost.event;

import java.time.LocalDate;

/**
 * 동행 프로필 생성 알림용. 커밋 뒤 다른 스레드에서 읽으므로 엔티티 대신 값만 담는다(지연 로딩 불가).
 * watchDate는 관람 날짜(항상 있다 - 일정이 있어야 작성할 수 있다).
 */
public record CompanionCreatedEvent(
        Long companionId,
        String concertTitle,
        String watchDay,       // "DAY1" 형식(작성 시점의 DAY 번호)
        LocalDate watchDate,
        String authorNickname,
        String messageToCompanion
) {
}