package com.loop.loop_backend.Concert.repository.ticket;

import com.loop.loop_backend.Concert.domain.ticket.ConcertGeneralSale;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface ConcertGeneralSaleRepository extends JpaRepository<ConcertGeneralSale, Long> {

    List<ConcertGeneralSale> findByConcert_Id(Long concertId);

    // 예매 알림을 켤 수 있는지: 사용자 화면에 보이는(예매 일시가 정해진) 일반예매가 있는지
    boolean existsByConcert_IdAndOpensAtIsNotNull(Long concertId);

    // 관리자 목록의 예매 등록 여부: 주어진 공연 중 예매 일시가 입력된 일반예매가 있는 공연 id (한 페이지를 한 번에 확인)
    @Query("SELECT DISTINCT s.concert.id FROM ConcertGeneralSale s WHERE s.concert.id IN :concertIds AND s.opensAt IS NOT NULL")
    List<Long> findConcertIdsWithOpensAt(@Param("concertIds") Collection<Long> concertIds);

    // 예매 알림 발송 대상: [from, to)에 예매가 열리는 공개 공연의 일반예매. 메일에 공연장 이름을 쓰므로 함께 가져온다
    @Query("SELECT s FROM ConcertGeneralSale s JOIN FETCH s.concert c LEFT JOIN FETCH c.linkedVenue " +
            "WHERE c.published = true AND s.opensAt >= :from AND s.opensAt < :to ORDER BY s.opensAt, s.id")
    List<ConcertGeneralSale> findPublishedOpeningBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}