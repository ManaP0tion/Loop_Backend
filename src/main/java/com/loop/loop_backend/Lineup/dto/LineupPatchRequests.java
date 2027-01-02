package com.loop.loop_backend.Lineup.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** 라인업 한 항목을 바꾸는 작은 요청들. 각각 즉시 저장된다. */
public final class LineupPatchRequests {

    private LineupPatchRequests() {
    }

    @Schema(description = "출연 일정 목록 교체 요청")
    public record Days(
            @NotEmpty
            @Schema(description = "출연할 공연 일정 id 목록. 1개 이상, 모두 이 공연의 일정이어야 한다(아니면 400)",
                    example = "[102, 103]", requiredMode = Schema.RequiredMode.REQUIRED)
            List<@NotNull Long> scheduleIds) {
    }

    @Schema(description = "순서 한 칸 이동 요청. 맨 앞에서 UP, 맨 뒤에서 DOWN은 변화 없음")
    public record Order(
            @NotNull
            @Schema(description = "이동 방향", example = "UP", requiredMode = Schema.RequiredMode.REQUIRED)
            Direction direction) {
    }

    @Schema(description = "노출 순서 통째 교체 요청(드래그 정렬)")
    public record Reorder(
            @NotEmpty
            @Schema(description = "공연의 라인업 항목 PK 전체를 새 노출 순서대로. 빠지거나 남는 항목이 있으면 400",
                    example = "[12, 10, 11]", requiredMode = Schema.RequiredMode.REQUIRED)
            List<@NotNull Long> lineupIds) {
    }

    @Schema(description = "헤드라이너 지정/해제 요청")
    public record Headliner(
            @NotNull
            @Schema(description = "헤드라이너 여부", example = "true", requiredMode = Schema.RequiredMode.REQUIRED)
            Boolean headliner) {
    }

    @Schema(description = "셋리 투표 켜기/끄기 요청")
    public record SetlistVote(
            @NotNull
            @Schema(description = "셋리 투표 여부", example = "true", requiredMode = Schema.RequiredMode.REQUIRED)
            Boolean enabled) {
    }

    @Schema(description = "예상 곡 수 변경 요청(셋리 투표 대상)")
    public record ExpectedSongCount(
            @Min(1)
            @Schema(description = "예상 곡 수(1 이상). null이면 비움 - 셋리스트에서 20곡으로 처리", example = "12",
                    types = {"integer", "null"})
            Integer expectedSongCount) {
    }

    public enum Direction { UP, DOWN }
}
