package com.loop.loop_backend.Admin.controller;

import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.Admin.service.AdminAccessLogService;
import com.loop.loop_backend.Lineup.dto.LineupAddRequest;
import com.loop.loop_backend.Lineup.dto.LineupItemResponse;
import com.loop.loop_backend.Lineup.dto.LineupPatchRequests.Direction;
import com.loop.loop_backend.Lineup.service.LineupService;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 관리자 라인업 API 요청·응답 요구사항(AD-04, BE-13):
// - 필수값(scheduleId, direction, headliner, enabled)이 없거나 형식이 틀리면 400이고 서비스까지 가지 않는다.
// - 출연일은 공연 일정 id로 보낸다(추가: scheduleId, 출연일 변경: scheduleIds). 응답 항목에는 표시용 days와 scheduleIds가 함께 나온다.
// - 응답은 항상 라인업 전체 목록. 중복 409, 없는 항목 404, 도메인 규칙 위반 400.
// - 추가·DAY 변경·삭제는 관리자 접근 기록을 남긴다.
class AdminLineupControllerTest {

    private static final String BASE = "/api/admin/concerts/{concertId}/lineup";
    private static final List<LineupItemResponse> LIST = List.of(
            new LineupItemResponse(10L, 3L, "YOASOBI", "요아소비", "https://img/yoasobi.png", Nationality.JP, List.of(1), List.of(101L), true, true, 1, 12),
            new LineupItemResponse(11L, 4L, "Yuuri", null, null, Nationality.JP, List.of(2, 3), List.of(102L, 103L), false, false, 2, null));

    private MockMvc mockMvc;
    private LineupService service;
    private ArtistRepository artistRepository;
    private AdminAccessLogService accessLog;

    @BeforeEach
    void setUp() {
        service = mock(LineupService.class);
        artistRepository = mock(ArtistRepository.class);
        accessLog = mock(AdminAccessLogService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminLineupController(service, artistRepository, accessLog))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    private void verifyLogged(String action) {
        verify(accessLog).log(any(), any(), eq(action), eq("CONCERT"), eq(1L), anyString());
    }

    // ---------- 목록 ----------

    @Test
    void 목록은_노출_순서대로_항목_필드를_모두_준다() throws Exception {
        when(service.list(1L)).thenReturn(LIST);

        mockMvc.perform(get(BASE, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].lineupId").value(10))
                .andExpect(jsonPath("$.data[0].artistId").value(3))
                .andExpect(jsonPath("$.data[0].name").value("YOASOBI"))
                .andExpect(jsonPath("$.data[0].nameKo").value("요아소비"))
                .andExpect(jsonPath("$.data[0].imageUrl").value("https://img/yoasobi.png"))
                .andExpect(jsonPath("$.data[0].days[0]").value(1))
                .andExpect(jsonPath("$.data[1].days[1]").value(3))
                .andExpect(jsonPath("$.data[1].scheduleIds[1]").value(103))
                .andExpect(jsonPath("$.data[0].headliner").value(true))
                .andExpect(jsonPath("$.data[0].setlistVoteEnabled").value(true))
                .andExpect(jsonPath("$.data[1].setlistVoteEnabled").value(false))
                .andExpect(jsonPath("$.data[0].displayOrder").value(1))
                .andExpect(jsonPath("$.data[0].expectedSongCount").value(12))
                .andExpect(jsonPath("$.data[1].name").value("Yuuri"));
    }

    @Test
    void 없는_공연이면_404() throws Exception {
        when(service.list(9L)).thenThrow(new BusinessException(ErrorCode.CONCERT_NOT_FOUND));

        mockMvc.perform(get(BASE, 9L)).andExpect(status().isNotFound());
    }

    // ---------- 추가 ----------

    @Test
    void DB_선택_요청은_그대로_서비스로_전달되고_기록이_남는다() throws Exception {
        when(service.add(eq(1L), any())).thenReturn(LIST);

        mockMvc.perform(post(BASE, 1L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleId\": 102, \"artistIds\": [3, 7]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));

        ArgumentCaptor<LineupAddRequest> captor = ArgumentCaptor.forClass(LineupAddRequest.class);
        verify(service).add(eq(1L), captor.capture());
        assertThat(captor.getValue().scheduleId()).isEqualTo(102L);
        assertThat(captor.getValue().artistIds()).containsExactly(3L, 7L);
        assertThat(captor.getValue().name()).isNull();
        verifyLogged("ADD_LINEUP");
    }

    @Test
    void 직접_입력_요청은_이름과_이미지가_전달된다() throws Exception {
        when(service.add(eq(1L), any())).thenReturn(LIST);

        mockMvc.perform(post(BASE, 1L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleId\": 101, \"name\": \"Vaundy\", \"imageUrl\": \"https://img/v.png\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<LineupAddRequest> captor = ArgumentCaptor.forClass(LineupAddRequest.class);
        verify(service).add(eq(1L), captor.capture());
        assertThat(captor.getValue().name()).isEqualTo("Vaundy");
        assertThat(captor.getValue().imageUrl()).isEqualTo("https://img/v.png");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "{\"artistIds\": [3]}",                                     // scheduleId 없음
            "{\"scheduleId\": \"DAY1\", \"artistIds\": [3]}",           // scheduleId 형식 오류
    })
    void 추가_요청이_잘못되면_400이고_서비스를_부르지_않는다(String body) throws Exception {
        mockMvc.perform(post(BASE, 1L).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service, accessLog);
    }

    @Test
    void 직접_입력_이름이_100자를_넘으면_400이고_서비스를_부르지_않는다() throws Exception {
        mockMvc.perform(post(BASE, 1L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleId\": 101, \"name\": \"" + "a".repeat(101) + "\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service, accessLog);
    }

    @Test
    void 같은_날_중복이면_409이고_기록을_남기지_않는다() throws Exception {
        when(service.add(eq(1L), any())).thenThrow(new BusinessException(ErrorCode.DUPLICATE_LINEUP));

        mockMvc.perform(post(BASE, 1L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleId\": 101, \"artistIds\": [3]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));

        verifyNoInteractions(accessLog);
    }

    @Test
    void 도메인_규칙_위반은_400() throws Exception {
        when(service.add(eq(1L), any())).thenThrow(new IllegalArgumentException("페스티벌이 아님"));

        mockMvc.perform(post(BASE, 1L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleId\": 101, \"artistIds\": [3]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void 이_공연의_일정이_아니면_400() throws Exception {
        when(service.add(eq(1L), any())).thenThrow(new BusinessException(ErrorCode.INVALID_CONCERT_SCHEDULE));

        mockMvc.perform(post(BASE, 1L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleId\": 999, \"artistIds\": [3]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(ErrorCode.INVALID_CONCERT_SCHEDULE.getMessage()));
    }

    // ---------- DAY 변경 · 삭제 ----------

    @Test
    @DisplayName("출연일 변경 요청은 일정 id 목록 그대로 서비스로 전달되고 기록이 남는다")
    void replaceSchedules_WithScheduleIds_DelegatesAndLogs() throws Exception {
        // given
        when(service.replaceSchedules(1L, 10L, List.of(102L, 103L))).thenReturn(LIST);

        // when & then
        mockMvc.perform(put(BASE + "/{lineupId}/days", 1L, 10L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleIds\": [102, 103]}"))
                .andExpect(status().isOk());
        verify(service).replaceSchedules(1L, 10L, List.of(102L, 103L));
        verifyLogged("UPDATE_LINEUP");
    }

    @Test
    @DisplayName("출연일이 없거나 빈 목록이거나 null이 섞이면 400이고 서비스를 호출하지 않는다")
    void replaceSchedules_WithMissingOrEmptyScheduleIds_Returns400() throws Exception {
        // when & then
        for (String body : List.of("{}", "{\"scheduleIds\": []}", "{\"scheduleIds\": [101, null]}")) {
            mockMvc.perform(put(BASE + "/{lineupId}/days", 1L, 10L).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test
    void 삭제는_서비스로_전달되고_기록이_남는다() throws Exception {
        when(service.delete(1L, 10L)).thenReturn(LIST.subList(1, 2));

        mockMvc.perform(delete(BASE + "/{lineupId}", 1L, 10L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));

        verifyLogged("DELETE_LINEUP");
    }

    @Test
    void 없는_라인업_항목이면_404() throws Exception {
        when(service.delete(1L, 99L)).thenThrow(new BusinessException(ErrorCode.LINEUP_NOT_FOUND));

        mockMvc.perform(delete(BASE + "/{lineupId}", 1L, 99L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    // ---------- 순서 · 헤드라이너 ----------

    @Test
    void 순서_이동_방향이_서비스로_전달된다() throws Exception {
        when(service.move(1L, 10L, Direction.DOWN)).thenReturn(LIST);

        mockMvc.perform(patch(BASE + "/{lineupId}/order", 1L, 10L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"direction\": \"DOWN\"}"))
                .andExpect(status().isOk());

        verify(service).move(1L, 10L, Direction.DOWN);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"{}", "{\"direction\": \"LEFT\"}"})
    void 순서_이동_방향이_없거나_틀리면_400(String body) throws Exception {
        mockMvc.perform(patch(BASE + "/{lineupId}/order", 1L, 10L).contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void 헤드라이너_지정이_서비스로_전달되고_없으면_400() throws Exception {
        when(service.changeHeadliner(1L, 10L, true)).thenReturn(LIST);

        mockMvc.perform(patch(BASE + "/{lineupId}/headliner", 1L, 10L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"headliner\": true}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch(BASE + "/{lineupId}/headliner", 1L, 10L).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verify(service, times(1)).changeHeadliner(anyLong(), anyLong(), anyBoolean());
        verify(service).changeHeadliner(1L, 10L, true);
    }

    @Test
    @DisplayName("셋리 투표 켜기/끄기 요청은 서비스로 전달되고 라인업 전체를 반환하며, enabled가 없으면 400이다")
    void changeSetlistVote_DelegatesAndRequiresEnabled() throws Exception {
        when(service.changeSetlistVote(1L, 11L, true)).thenReturn(LIST);

        mockMvc.perform(patch(BASE + "/{lineupId}/setlist-vote", 1L, 11L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));
        mockMvc.perform(patch(BASE + "/{lineupId}/setlist-vote", 1L, 11L).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verify(service, times(1)).changeSetlistVote(anyLong(), anyLong(), anyBoolean());
        verify(service).changeSetlistVote(1L, 11L, true);
    }

    @Test
    @DisplayName("셋리 투표 대상이 3명을 넘거나 헤드라이너를 끄는 등 규칙 위반은 400, 셋리스트·투표가 있으면 409다")
    void changeSetlistVote_WhenRuleViolated_Returns400Or409() throws Exception {
        when(service.changeSetlistVote(1L, 11L, true)).thenThrow(new IllegalArgumentException("셋리 투표 대상은 최대 3명"));
        when(service.changeSetlistVote(1L, 12L, false))
                .thenThrow(new BusinessException(ErrorCode.PERFORMANCE_HAS_SETLIST_DATA));

        mockMvc.perform(patch(BASE + "/{lineupId}/setlist-vote", 1L, 11L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": true}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(BASE + "/{lineupId}/setlist-vote", 1L, 12L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": false}"))
                .andExpect(status().isConflict());
    }

    // ---------- 헤드라이너 예상 셋리스트 ----------

    @Test
    @DisplayName("헤드라이너 예상 곡 수 변경 요청은 서비스로 전달되고 라인업 전체를 반환한다")
    void changeExpectedSongCount_WithValidCount_DelegatesToService() throws Exception {
        // given
        when(service.changeExpectedSongCount(1L, 10L, 12)).thenReturn(LIST);

        // when & then
        mockMvc.perform(patch(BASE + "/{lineupId}/expected-song-count", 1L, 10L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedSongCount\": 12}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].expectedSongCount").value(12));
        verify(service).changeExpectedSongCount(1L, 10L, 12);
    }

    @Test
    @DisplayName("예상 곡 수가 1 미만이면 400이고 서비스를 호출하지 않는다")
    void changeExpectedSongCount_WithZero_Returns400() throws Exception {
        // when & then
        mockMvc.perform(patch(BASE + "/{lineupId}/expected-song-count", 1L, 10L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedSongCount\": 0}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("셋리스트나 투표가 있는 헤드라이너를 삭제하면 409이고 기록을 남기지 않는다")
    void delete_WhenSetlistDataExists_Returns409() throws Exception {
        // given
        when(service.delete(1L, 10L)).thenThrow(new BusinessException(ErrorCode.PERFORMANCE_HAS_SETLIST_DATA));

        // when & then
        mockMvc.perform(delete(BASE + "/{lineupId}", 1L, 10L))
                .andExpect(status().isConflict());
        verifyNoInteractions(accessLog);
    }
}
