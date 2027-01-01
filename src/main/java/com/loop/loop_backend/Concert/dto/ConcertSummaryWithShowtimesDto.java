package com.loop.loop_backend.Concert.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.loop.loop_backend.Concert.domain.Concert;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 공연 한 건 조회(GET /api/concerts/{id}) 응답. 동행 화면이 관람일(scheduleId)을 고를 수 있게 공연 일정을 함께 준다.
 * 기존 응답(ConcertSummaryDto)의 필드는 그대로 펼쳐서(@JsonUnwrapped) 같은 JSON 모양을 유지하고 showtimes만 더한다.
 * ConcertSummaryDto는 공연 목록·스크랩·캐시에서도 쓰므로 거기에 일정을 넣지 않는다 - 목록 응답과 캐시 크기를 바꾸지 않으려고.
 */
@Schema(description = "공연 조회 응답(공연 요약 + 공연 일정)")
public record ConcertSummaryWithShowtimesDto(

        @JsonUnwrapped
        ConcertSummaryDto concert,

        @Schema(description = "공연 일정(DAY별 시각). 날짜순이고 이어지지 않은 날짜도 DAY가 이어진다. 날짜 미정이면 빈 목록",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<ConcertShowtimeDto> showtimes
) {

    public static ConcertSummaryWithShowtimesDto from(Concert concert) {
        return new ConcertSummaryWithShowtimesDto(ConcertSummaryDto.from(concert), ConcertShowtimeDto.byDay(concert));
    }
}
