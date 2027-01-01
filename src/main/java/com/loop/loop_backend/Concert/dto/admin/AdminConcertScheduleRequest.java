package com.loop.loop_backend.Concert.dto.admin;

import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** 어드민 공연 등록·수정의 공연 일정 한 건. 날짜마다 한 건이고 시각은 미정이면 null. */
@Schema(description = "공연 일정 한 건(날짜 + 시작 시각)")
public record AdminConcertScheduleRequest(

        @NotNull
        @Schema(description = "공연 날짜(필수). 같은 공연 안에서 겹치면 400", example = "2026-12-05",
                requiredMode = Schema.RequiredMode.REQUIRED)
        LocalDate date,

        @Schema(description = "시작 시각(HH:mm). 미정이면 null", example = "18:00", types = {"string", "null"})
        LocalTime startTime
) {

    public static List<ConcertSchedule.Slot> toSlots(List<AdminConcertScheduleRequest> requests) {
        return requests.stream().map(r -> new ConcertSchedule.Slot(r.date(), r.startTime())).toList();
    }
}
