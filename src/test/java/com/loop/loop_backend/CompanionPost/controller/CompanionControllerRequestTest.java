package com.loop.loop_backend.CompanionPost.controller;

import com.loop.loop_backend.CompanionPost.dto.CompanionRequestDto;
import com.loop.loop_backend.CompanionPost.dto.CompanionUpdateRequestDto;
import com.loop.loop_backend.CompanionPost.service.CompanionService;
import com.loop.loop_backend.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 동행 프로필 요청 요구사항(일정 구조 STEP 6):
// - 작성은 관람일(scheduleId)이 필수다. 없으면 400이고 서비스까지 가지 않는다.
// - 수정은 공연·관람일을 받지 않는다(관람일은 바꿀 수 없다). scheduleId 없이도 수정되고,
//   예전처럼 concertId·scheduleId·watchDay를 함께 보내도 무시된다(모르는 필드는 읽지 않는 앱 Jackson 설정 기준).
// - 동행 목록·내 프로필 조회는 관람일을 scheduleId로 거른다.
class CompanionControllerRequestTest {

    private static final Long USER_ID = 1L;

    private MockMvc mockMvc;
    private CompanionService service;

    @BeforeEach
    void setUp() {
        service = mock(CompanionService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new CompanionController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver(), new PageableHandlerMethodArgumentResolver())
                // 앱(Spring Boot 자동 설정)과 같은 Jackson 설정 - 모르는 필드는 실패시키지 않는다
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, Collections.emptyList()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 작성은_관람일이_없으면_400이고_서비스를_부르지_않는다() throws Exception {
        mockMvc.perform(post("/api/companions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"concertId\": 10, \"activities\": [\"MEAL\"]}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void 작성은_관람일_scheduleId를_그대로_서비스로_넘긴다() throws Exception {
        mockMvc.perform(post("/api/companions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"concertId\": 10, \"scheduleId\": 1001, \"activities\": [\"MEAL\"]}"))
                .andExpect(status().is2xxSuccessful());

        ArgumentCaptor<CompanionRequestDto> captor = ArgumentCaptor.forClass(CompanionRequestDto.class);
        verify(service).createCompanion(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().getScheduleId()).isEqualTo(1001L);
    }

    @Test
    void 수정은_관람일_없이도_된다() throws Exception {
        mockMvc.perform(put("/api/companions/{id}", 5L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activities\": [\"MEAL\"], \"messageToCompanion\": \"반가워요\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<CompanionUpdateRequestDto> captor = ArgumentCaptor.forClass(CompanionUpdateRequestDto.class);
        verify(service).updateCompanion(eq(USER_ID), eq(5L), captor.capture());
        assertThat(captor.getValue().getMessageToCompanion()).isEqualTo("반가워요");
    }

    @Test
    void 수정에_예전처럼_공연_관람일을_보내도_무시되고_수정된다() throws Exception {
        mockMvc.perform(put("/api/companions/{id}", 5L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"concertId\": 10, \"scheduleId\": 1002, \"watchDay\": \"DAY2\", \"activities\": [\"MEAL\"]}"))
                .andExpect(status().isOk());

        verify(service).updateCompanion(eq(USER_ID), eq(5L), any(CompanionUpdateRequestDto.class));
    }

    @Test
    void 수정도_활동은_필수다() throws Exception {
        mockMvc.perform(put("/api/companions/{id}", 5L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"messageToCompanion\": \"반가워요\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void 동행_목록과_내_프로필은_관람일을_scheduleId로_거른다() throws Exception {
        mockMvc.perform(get("/api/companions/watching").param("concertId", "10").param("scheduleId", "1001"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/companions/me/current").param("concertId", "10").param("scheduleId", "1001"))
                .andExpect(status().isOk());

        verify(service).getWatchingCompanions(eq(USER_ID), eq(10L), eq(1001L), any(), any(), any());
        verify(service).getMyCompanion(USER_ID, 10L, 1001L);
    }

    @Test
    void 동행_목록은_관람일이_없으면_400이다() throws Exception {
        mockMvc.perform(get("/api/companions/watching").param("concertId", "10"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }
}
