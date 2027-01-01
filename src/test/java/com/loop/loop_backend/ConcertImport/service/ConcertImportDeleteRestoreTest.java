package com.loop.loop_backend.ConcertImport.service;

import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.ConcertImport.domain.ConcertImport;
import com.loop.loop_backend.ConcertImport.domain.ImportStatus;
import com.loop.loop_backend.ConcertImport.repository.ConcertImportRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

// 공연 복원 요구사항: 삭제된 공연의 대기열 행을 복원하면 검토 대기로 돌아간다.
// (공연을 지울 때 대기열 행을 삭제됨으로 바꾸는 것은 공통 공연 삭제 로직이 한다 - ConcertDeletionServiceTest)
@ExtendWith(MockitoExtension.class)
class ConcertImportDeleteRestoreTest {

    @Mock ConcertImportRepository importRepository;
    @Mock ConcertRepository concertRepository;
    @InjectMocks ConcertImportService service; // 여기에 쓰지 않는 의존성은 null로 둔다

    private final ConcertImport pendingImport = ConcertImport.builder()
            .kopisId("PF287093")
            .title("Vaundy ASIA ARENA TOUR HORO IN SEOUL")
            .suggestedCategory(ConcertCategory.STAGE)
            .status(ImportStatus.PENDING)
            .build();

    private ConcertImport deletedImport() {
        pendingImport.markApproved(31L);
        pendingImport.markDeleted();
        return pendingImport;
    }

    @Test
    @DisplayName("삭제된 공연을 복원하면 검토 대기로 돌아가고 다시 승인할 수 있다")
    void restore_WhenDeleted_ReturnsToPending() {
        when(importRepository.findById(14L)).thenReturn(Optional.of(deletedImport()));
        when(concertRepository.existsByKopisId("PF287093")).thenReturn(false);

        service.restore(14L);

        assertThat(pendingImport.getStatus()).isEqualTo(ImportStatus.PENDING);
        assertThat(pendingImport.getReviewedAt()).isNull();
    }

    @Test
    @DisplayName("삭제 상태가 아닌 행은 복원할 수 없다")
    void restore_WhenNotDeleted_ThrowsImportNotDeleted() {
        pendingImport.markRejected("");
        when(importRepository.findById(14L)).thenReturn(Optional.of(pendingImport));

        assertThatThrownBy(() -> service.restore(14L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IMPORT_NOT_DELETED));
        assertThat(pendingImport.getStatus()).isEqualTo(ImportStatus.REJECTED);
    }

    @Test
    @DisplayName("같은 KOPIS 공연이 이미 등록돼 있으면 복원할 수 없다")
    void restore_WhenConcertAlreadyRegistered_ThrowsConflict() {
        when(importRepository.findById(14L)).thenReturn(Optional.of(deletedImport()));
        when(concertRepository.existsByKopisId("PF287093")).thenReturn(true);

        assertThatThrownBy(() -> service.restore(14L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONCERT_ALREADY_REGISTERED));
        assertThat(pendingImport.getStatus()).isEqualTo(ImportStatus.DELETED);
    }

    @Test
    @DisplayName("삭제된 행은 복원 전에 승인할 수 없다")
    void approve_WhenDeleted_ThrowsAlreadyProcessed() {
        when(importRepository.findById(14L)).thenReturn(Optional.of(deletedImport()));

        assertThatThrownBy(() -> service.approve(14L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IMPORT_ALREADY_PROCESSED));
    }
}
