package com.loop.loop_backend.CompanionHeart.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "하트 탭 메인화면 - 하트한 공연 목록")
public record HeartedConcertListDto(
        @Schema(description = "하트한 공연 전체 수(종료된 공연 포함). size와 상관없이 전체를 센다 - 전체보기 버튼 판단용", example = "7",
                requiredMode = Schema.RequiredMode.REQUIRED)
        long totalCount,

        @Schema(description = "종료(CLOSED)되지 않은 공연이 위, 종료된 공연이 아래. 각각 최근 하트한 순, size만큼",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<HeartedConcertSummaryDto> concerts
) {
}
