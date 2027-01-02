package com.loop.loop_backend.Lineup.dto;

import com.loop.loop_backend.Artist.domain.Nationality;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 라인업 추가. 두 방식 중 하나만 보낸다.
 * - DB 선택: artistIds (아티스트 관리에 등록된 아티스트 여러 명)
 * - 직접 입력: name (+ imageUrl, nationality) - 아티스트 DB에도 새로 저장된다
 */
@Schema(description = "라인업 추가 요청. artistIds(DB 선택)와 name(직접 입력) 중 하나만 보낸다")
public record LineupAddRequest(

        @NotNull
        @Schema(description = "출연할 공연 일정 id(공연 상세의 schedules[].scheduleId). 이 공연의 일정이 아니면 400",
                example = "101", requiredMode = Schema.RequiredMode.REQUIRED)
        Long scheduleId,

        @Schema(description = "DB 선택: 아티스트 PK 목록. 순서대로 라인업 맨 뒤에 붙는다", example = "[3, 7]",
                types = {"array", "null"})
        List<Long> artistIds,

        @Size(max = 100)
        @Schema(description = "직접 입력: 아티스트 이름", example = "Vaundy", types = {"string", "null"})
        String name,

        @Size(max = 500)
        @Schema(description = "직접 입력: 아티스트 이미지 URL(이미지 업로드 API로 받은 값). 없으면 null", types = {"string", "null"})
        String imageUrl,

        @Schema(description = "직접 입력: 아티스트 국적(JP 일본, KR 국내, OVERSEAS 해외). 없으면 null",
                example = "JP", types = {"string", "null"})
        Nationality nationality
) {
}
