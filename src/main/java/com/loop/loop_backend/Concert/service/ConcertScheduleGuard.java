package com.loop.loop_backend.Concert.service;

import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ConstraintViolations;
import com.loop.loop_backend.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.util.Collection;

/**
 * 공연 일정 삭제(날짜 제거·날짜 변경) 보호. 라인업·동행글이 가리키는 일정은 지울 수 없다(요청서 4-5).
 * 시각만 바꾸거나 DAY 번호만 바뀌는 경우는 일정이 지워지지 않으므로 여기까지 오지 않는다.
 *
 * 두 겹으로 막는다:
 * 1) 지우기 전에 참조를 검사해 409 - 동행글이 먼저다(유저가 쓴 글이라 관리자가 정리할 수 없고, 관리자는 라인업을 직접 고칠 수 있다).
 * 2) 검사 뒤 동시 등록으로 참조가 생기면 DB FK(RESTRICT)가 DELETE를 막는다 - 그 예외를 같은 409로 바꾼다(translate).
 */
@Component
@RequiredArgsConstructor
public class ConcertScheduleGuard {

    private final CompanionPostRepository companionPostRepository;
    private final PerformanceRepository performanceRepository;

    public void requireUnreferenced(Collection<Long> scheduleIds) {
        if (scheduleIds.isEmpty()) return;
        if (companionPostRepository.existsBySchedule_IdIn(scheduleIds)) {
            throw new BusinessException(ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
        }
        if (performanceRepository.existsByScheduleIdIn(scheduleIds)) {
            throw new BusinessException(ErrorCode.CONCERT_SCHEDULE_HAS_LINEUP);
        }
    }

    /** 일정 DELETE가 참조 FK에 걸린 예외면 409로 바꾸고, 아니면 그대로 돌려준다(호출한 쪽이 다시 던진다). */
    public RuntimeException translate(DataIntegrityViolationException e) {
        if (ConstraintViolations.violated(e, CompanionPost.FK_SCHEDULE)) {
            return new BusinessException(ErrorCode.CONCERT_SCHEDULE_HAS_COMPANION);
        }
        if (ConstraintViolations.violated(e, Performance.FK_SCHEDULE)) {
            return new BusinessException(ErrorCode.CONCERT_SCHEDULE_HAS_LINEUP);
        }
        return e;
    }
}
