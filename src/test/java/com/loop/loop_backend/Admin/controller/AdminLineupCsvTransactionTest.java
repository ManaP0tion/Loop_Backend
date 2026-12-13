package com.loop.loop_backend.Admin.controller;

import com.loop.loop_backend.Admin.service.AdminAccessLogService;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Lineup.service.LineupService;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.Setlist.service.SetlistDataGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

// 라인업 CSV 업로드에서 한 행이 실패(DAY 범위 밖 등)해도 나머지 행은 저장되고 200이어야 한다.
// 컨트롤러 메서드 전체를 한 트랜잭션으로 묶으면 실패 행이 rollback-only를 남겨 커밋 시 UnexpectedRollbackException(500)이 된다.
// Mockito 컨트롤러 테스트는 트랜잭션이 없어 이 문제를 못 보므로, 실제 DB(H2)와 스프링 빈(프록시)으로 확인한다.
@DataJpaTest
@Import({AdminLineupController.class, LineupService.class, SetlistDataGuard.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AdminLineupCsvTransactionTest {

    @Autowired private AdminLineupController controller;
    @Autowired private ConcertRepository concertRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @MockitoBean private AdminAccessLogService accessLog;

    @Test
    @DisplayName("CSV 중 일부 행이 실패해도 나머지 행은 저장되고 실패 행 번호만 돌려준다")
    void importLineupCsv_WhenOneRowFails_SavesOtherRows() throws Exception {
        // given: 2일짜리 페스티벌, 2행은 DAY 3(범위 밖)
        Concert festival = concertRepository.save(Concert.builder()
                .title("CSV 트랜잭션 테스트 페스티벌")
                .category(ConcertCategory.FESTIVAL)
                .startDate(LocalDate.of(2027, 8, 1))
                .endDate(LocalDate.of(2027, 8, 2))
                .build());
        String csv = "name,day,nationality\nCsvArtistA,1,KR\nCsvArtistB,3,JP\nCsvArtistC,2,\n";
        MockMultipartFile file = new MockMultipartFile("file", "lineup.csv", "text/csv",
                csv.getBytes(StandardCharsets.UTF_8));

        // when
        var result = controller.importLineupCsv(1L, new MockHttpServletRequest(), festival.getId(), file)
                .getBody().getData();

        // then
        assertThat(result.added()).isEqualTo(2);
        assertThat(result.failedRows()).containsExactly(2L);
        assertThat(performanceRepository.findByConcertIdOrderByDisplayOrderAsc(festival.getId())).hasSize(2);
    }
}
