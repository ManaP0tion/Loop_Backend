package com.loop.loop_backend.Concert.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/** 공개 응답의 공연 일정(DAY별 시각). 예정·지난 상세, 동행 화면의 공연 조회(GET /api/concerts/{id}) 공통. */
@Schema(description = "공연 일정(DAY별 시각)")
public record ConcertShowtimeDto(

        @Schema(description = "공연 일정 id. 동행 작성·조회(scheduleId)에 쓴다. 일정의 날짜가 같으면 수정해도 유지된다",
                example = "101", requiredMode = Schema.RequiredMode.REQUIRED)
        Long scheduleId,

        @Schema(description = "DAY 번호(1부터, 날짜순). 표시용 - 가운데 날짜가 추가되면 바뀔 수 있으니 저장·식별에는 scheduleId를 쓴다",
                requiredMode = Schema.RequiredMode.REQUIRED)
        int day,

        @Schema(description = "날짜", requiredMode = Schema.RequiredMode.REQUIRED)
        LocalDate date,

        @Schema(description = "시작 시각(HH:mm). 미정이면 null", types = {"string", "null"})
        @JsonFormat(pattern = "HH:mm")
        LocalTime startTime
) {

    /**
     * 공연 일정을 날짜순으로 돌려준다(날짜 미정이면 빈 목록). DAY 번호도 날짜순이라 이어지지 않은 날짜도 DAY가 이어진다.
     * 예전에는 시작일~종료일을 하루씩 돌며 DAY를 만들고, 시각 행이 없던 공연은 KOPIS 공연 시간 안내를 그때그때 해석했다.
     * 이제 일정이 날짜의 원본이고, 예전 공연의 KOPIS 시각은 데이터 이관 때 일정에 채운다(STEP 7) - 여기서는 해석하지 않는다.
     */
    public static List<ConcertShowtimeDto> byDay(Concert concert) {
        List<ConcertSchedule> schedules = concert.getSchedules();
        List<ConcertShowtimeDto> result = new ArrayList<>(schedules.size());
        for (int i = 0; i < schedules.size(); i++) {
            ConcertSchedule schedule = schedules.get(i);
            result.add(new ConcertShowtimeDto(schedule.getId(), i + 1, schedule.getDate(), schedule.getStartTime()));
        }
        return result;
    }
}
