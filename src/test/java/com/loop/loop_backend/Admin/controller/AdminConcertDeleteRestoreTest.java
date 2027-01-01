package com.loop.loop_backend.Admin.controller;

import com.loop.loop_backend.Admin.service.AdminAccessLogService;
import com.loop.loop_backend.Chat.repository.ChatRoomRepository;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Concert.service.ConcertDeletionService;
import com.loop.loop_backend.ConcertImport.service.ConcertImportService;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 공연 삭제 · 복원 요구사항: 공연을 지우면 대기열 행이 삭제됨 상태로 남고, 복원하면 선별 대기로 돌아간다.
@ExtendWith(MockitoExtension.class)
class AdminConcertDeleteRestoreTest {

    @Mock ConcertRepository concertRepository;
    @Mock ChatRoomRepository chatRoomRepository;
    @Mock ConcertImportService concertImportService;
    @Mock ConcertDeletionService concertDeletionService;
    @Mock AdminAccessLogService accessLog;
    @InjectMocks AdminController controller; // 여기에 쓰지 않는 의존성은 null로 둔다

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    @Test
    @DisplayName("공연 삭제는 공통 공연 삭제 로직에 맡긴다(대기열 삭제 표시·채팅방 정리·참조 데이터 먼저 삭제는 ConcertDeletionServiceTest)")
    void deleteConcert_DelegatesToConcertDeletionService() throws Exception {
        mockMvc.perform(delete("/api/admin/concerts/{id}", 31L))
                .andExpect(status().isOk());

        verify(concertDeletionService).delete(31L);
    }

    @Test
    @DisplayName("복원 요청은 검토 큐 id로 복원을 처리한다")
    void restoreImport_WhenDeleted_Returns200() throws Exception {
        mockMvc.perform(post("/api/admin/concert-imports/{id}/restore", 14L))
                .andExpect(status().isOk());

        verify(concertImportService).restore(14L);
    }

    @Test
    @DisplayName("삭제 상태가 아닌 행을 복원하면 409를 반환한다")
    void restoreImport_WhenNotDeleted_Returns409() throws Exception {
        doThrow(new BusinessException(ErrorCode.IMPORT_NOT_DELETED)).when(concertImportService).restore(14L);

        mockMvc.perform(post("/api/admin/concert-imports/{id}/restore", 14L))
                .andExpect(status().isConflict());
    }
}
