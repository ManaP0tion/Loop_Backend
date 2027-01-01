package com.loop.loop_backend.Performance.service;

import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.Setlist.service.SetlistDataGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 공연을 저장·수정한 뒤 출연 정보를 공연에 맞춘다. Concert는 출연 정보를 모르므로 공연을 바꾸는 모든 경로가 이걸 부른다
 * (관리자 공연 등록·수정, KOPIS 승인). 바뀐 게 없으면 지워지거나 바뀌는 행이 없다.
 * - 유형이 바뀌면 기존 출연 정보를 모두 지운다(페스티벌 라인업과 단독 공연 출연 정보는 서로 다른 데이터).
 * - 페스티벌: 라인업은 관리자가 직접 관리한다. 출연 중인 날짜는 일정에서 지울 수 없어서(ConcertScheduleGuard 409)
 *   일정이 바뀌어도 여기서 정리할 출연일이 없다(예전에는 기간이 줄면 범위 밖 DAY를 잘라냈다). 예상 곡 수는 라인업에서 셋리 투표 대상별로 정한다.
 * - 단독 공연: Concert.artist에 맞춰 출연 정보 1건을 만들거나 아티스트를 바꾸거나 지운다. 예상 곡 수는 여기에 둔다.
 * 셋리스트·투표가 붙은 출연 정보를 지우게 되면 409 - 호출한 쪽 트랜잭션이 롤백되어 공연 변경도 반영되지 않는다.
 */
@Component
@RequiredArgsConstructor
public class PerformanceSync {

    private final PerformanceRepository performanceRepository;
    private final SetlistDataGuard setlistDataGuard;

    /** expectedSongCount: 단독 공연 예상 곡 수. null이면 변경 없음. */
    public void sync(Concert concert, boolean categoryChanged, Integer expectedSongCount) {
        Long concertId = concert.getId();
        if (concert.isFestival()) {
            if (expectedSongCount != null) {
                throw new IllegalArgumentException("페스티벌 예상 곡 수는 라인업에서 셋리 투표 대상별로 정한다");
            }
            if (categoryChanged) dropAll(concertId);
            return;
        }
        if (categoryChanged || concert.getArtist() == null) {
            dropAll(concertId);
        }
        if (concert.getArtist() == null) {
            if (expectedSongCount != null) {
                throw new IllegalArgumentException("아티스트 없이 예상 곡 수를 정할 수 없다");
            }
            return;
        }
        // 아티스트를 바꿔도 출연 정보는 그대로 두고 아티스트만 바꾼다 - 이미 받은 투표·셋리스트는 남는다(기존 동작 유지)
        Performance solo = performanceRepository.findFirstByConcertId(concertId)
                .orElseGet(() -> performanceRepository.save(Performance.solo(concert, concert.getArtist())));
        solo.changeArtist(concert.getArtist());
        if (expectedSongCount != null) solo.changeExpectedSongCount(expectedSongCount);
    }

    /** 공연의 출연 정보를 모두 지운다. 셋리스트·투표가 있으면 409 - 아무것도 지우기 전에 검사한다. */
    private void dropAll(Long concertId) {
        List<Performance> all = performanceRepository.findByConcertId(concertId);
        setlistDataGuard.requireNone(all.stream().map(Performance::getId).toList());
        performanceRepository.deleteAll(all);
        // 다음 조회(단독 공연 출연 정보 찾기)가 지운 행을 다시 보지 않게 바로 반영한다
        performanceRepository.flush();
    }
}
