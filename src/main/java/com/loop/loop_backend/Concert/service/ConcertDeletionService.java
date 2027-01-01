package com.loop.loop_backend.Concert.service;

import com.loop.loop_backend.Chat.repository.ChatRoomRepository;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.ConcertImport.domain.ConcertImport;
import com.loop.loop_backend.ConcertImport.repository.ConcertImportRepository;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공연 전체 삭제. 어드민 공연 삭제와 아티스트 삭제(그 아티스트의 공연)가 같은 정리 규칙을 쓰도록 여기 한 곳에 둔다.
 * 개별 일정 삭제(어드민 공연 수정의 날짜 제거)와 다르다 - 그쪽은 참조가 있으면 409로 막고, 여기는 공연과 함께 모두 지운다.
 *
 * 순서가 중요하다. 일정(concert_schedules)을 참조하는 동행글·출연 정보는 FK가 RESTRICT라서,
 * 공연을 먼저 지우면 일정이 지워지는 순간 FK에 걸려 삭제 전체가 실패한다(MySQL에서 재현 - ConcertScheduleReferenceMySqlTest).
 * 1) 채팅방의 공연 id 스냅샷 정리, 수집 공연(ConcertImport) 삭제 표시 - DB 연쇄가 닿지 않는 값들
 * 2) 동행글 - 하트·활동은 DB CASCADE, 채팅방은 글 연결만 NULL로 끊겨 남는다(대화 보존)
 * 3) 출연 정보 - 셋리스트·투표·출연 일정 연결은 DB CASCADE
 * 4) 공연 - 일정은 JPA cascade, 별칭·예매·스크랩·예매 알림은 DB CASCADE
 * 셋리스트가 있어도 막지 않는다(공연을 통째로 지우는 것이라 기존 동작과 같다). 한 트랜잭션이라 중간에 실패하면 모두 롤백된다.
 */
@Service
@RequiredArgsConstructor
public class ConcertDeletionService {

    private final ConcertRepository concertRepository;
    private final CompanionPostRepository companionPostRepository;
    private final PerformanceRepository performanceRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ConcertImportRepository concertImportRepository;

    @Transactional
    public void delete(Long concertId) {
        if (!concertRepository.existsById(concertId)) throw new BusinessException(ErrorCode.CONCERT_NOT_FOUND);
        // ChatRoom.concertId는 post와 별개로 저장된 스냅샷이라 DB 연쇄가 닿지 않는다 - 지워진 공연 id가 남지 않게 비운다
        chatRoomRepository.clearConcertId(concertId);
        // 수집 공연은 삭제 표시로 바꿔 다시 복원·승인할 수 있게 둔다. 수집 공연 없이 직접 만든 공연이면 아무것도 하지 않는다
        concertImportRepository.findByPublishedConcertId(concertId).forEach(ConcertImport::markDeleted);
        companionPostRepository.deleteAllByConcertId(concertId);
        performanceRepository.deleteAllByConcertId(concertId);
        concertRepository.deleteById(concertId);
        concertRepository.flush();
    }
}
