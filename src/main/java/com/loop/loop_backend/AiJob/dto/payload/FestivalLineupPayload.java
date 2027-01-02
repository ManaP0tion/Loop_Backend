package com.loop.loop_backend.AiJob.dto.payload;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDate;
import java.util.List;

/**
 * FESTIVAL_LINEUP payload = AI 서버 POST /api/ai/festivals/lineup 요청 본문.
 * startDate가 DAY 1 기준이라 필수 - 없으면 작업을 만들지 않는다(서비스에서 400).
 * showDates: 실제 공연 날짜 목록(날짜순, 비연속 공연이면 사이의 빈 날이 없다). startDate·endDate는 그 첫날·마지막 날이다.
 * 기존 워커는 startDate~endDate를 연속으로 보므로, 비연속 공연을 정확히 다루려면 워커가 showDates를 써야 한다(별도 작업).
 */
public record FestivalLineupPayload(
        Long concertId,
        String title,
        List<String> titleAliases,   // 한글 별칭이 앞에 오도록 정렬된 목록
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate startDate,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate endDate,
        String venueName,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") List<LocalDate> showDates
) {
    public FestivalLineupPayload {
        titleAliases = titleAliases == null ? List.of() : List.copyOf(titleAliases);
        showDates = showDates == null ? List.of() : List.copyOf(showDates);
    }
}