package com.loop.loop_backend.Concert.repository.ticket;

import com.loop.loop_backend.Concert.domain.ticket.ConcertPresale;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface ConcertPresaleRepository extends JpaRepository<ConcertPresale, Long> {

    List<ConcertPresale> findByConcert_Id(Long concertId);

    // 예매 알림을 켤 수 있는지: 사용자 화면에 보이는(예매 일시가 정해진) 선예매가 있는지
    boolean existsByConcert_IdAndOpensAtIsNotNull(Long concertId);

    // 관리자 목록의 예매 등록 여부: 주어진 공연 중 예매 일시가 입력된 선예매가 있는 공연 id (한 페이지를 한 번에 확인)
    @Query("SELECT DISTINCT p.concert.id FROM ConcertPresale p WHERE p.concert.id IN :concertIds AND p.opensAt IS NOT NULL")
    List<Long> findConcertIdsWithOpensAt(@Param("concertIds") Collection<Long> concertIds);

    // 예매 알림 발송 대상: [from, to)에 예매가 열리는 공개 공연의 선예매. 메일에 공연장 이름을 쓰므로 함께 가져온다
    @Query("SELECT p FROM ConcertPresale p JOIN FETCH p.concert c LEFT JOIN FETCH c.linkedVenue " +
            "WHERE c.published = true AND p.opensAt >= :from AND p.opensAt < :to ORDER BY p.opensAt, p.id")
    List<ConcertPresale> findPublishedOpeningBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}