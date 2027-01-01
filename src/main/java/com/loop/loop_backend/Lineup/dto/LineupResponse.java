package com.loop.loop_backend.Lineup.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/**
 * 페스티벌 라인업(NO.41·42). 한 번에 전부 내려주고 DAY 탭은 프론트가 각 항목의 days로 거른다(아티스트당 한 항목).
 * 헤드라이너 미리보기는 artists에서 headliner=true를 순서대로 고른다(3팀 미만이면 숨김, 초과면 앞 3팀).
 * 셋리 투표 칩은 setlistVoteArtists를 그대로 그린다 - 대상·순서·인원(최대 3명)은 서버가 정한다.
 */
@Schema(description = "페스티벌 라인업. 라인업이 아직 없거나 페스티벌이 아니면 artists가 빈 목록")
public record LineupResponse(

        @Schema(description = "공연 일정의 DAY 목록(날짜순). 1개면 DAY 탭 없이 목록만 보여준다. 날짜 미정이거나 페스티벌이 아니면 빈 목록",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<Day> days,

        @Schema(description = "셋리 투표 대상 아티스트(셋리 투표 칩). 헤드라이너(자동 포함) + 관리자가 셋리 투표를 켠 아티스트, 최대 3명. " +
                "순서는 헤드라이너 먼저, 그다음 노출 순서(displayOrder). 대상이 없거나 페스티벌이 아니면 빈 목록",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<SetlistVoteArtist> setlistVoteArtists,

        @Schema(description = "라인업 전체. 관리자가 정한 노출 순서대로(전체 탭에 그대로 사용)",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<LineupItemResponse> artists
) {

    @Schema(description = "셋리 투표 칩 아티스트. lineupId로 셋리스트·투표 API(/performances/{performanceId})를 부른다")
    public record SetlistVoteArtist(
            @Schema(description = "라인업 항목 PK = 셋리스트·투표 API의 performanceId", example = "61",
                    requiredMode = Schema.RequiredMode.REQUIRED) Long lineupId,
            @Schema(description = "아티스트 PK", example = "30", requiredMode = Schema.RequiredMode.REQUIRED) Long artistId,
            @Schema(description = "아티스트 이름", example = "Mrs. GREEN APPLE", requiredMode = Schema.RequiredMode.REQUIRED) String name,
            @Schema(description = "아티스트 한글 이름", types = {"string", "null"}) String nameKo,
            @Schema(description = "아티스트 이미지 URL", types = {"string", "null"}) String imageUrl,
            @Schema(description = "헤드라이너 여부", requiredMode = Schema.RequiredMode.REQUIRED) boolean headliner) {

        public static SetlistVoteArtist from(LineupItemResponse item) {
            return new SetlistVoteArtist(item.lineupId(), item.artistId(), item.name(), item.nameKo(), item.imageUrl(),
                    item.headliner());
        }
    }

    @Schema(description = "DAY(공연 일정 하나)")
    public record Day(
            @Schema(description = "공연 일정 id. 라인업 항목의 scheduleIds와 같은 값이다", example = "101",
                    requiredMode = Schema.RequiredMode.REQUIRED) Long scheduleId,
            @Schema(description = "DAY 번호(1부터, 날짜순). 이어지지 않은 날짜도 번호는 이어진다", example = "1",
                    requiredMode = Schema.RequiredMode.REQUIRED) int day,
            @Schema(description = "날짜", example = "2026-11-20", requiredMode = Schema.RequiredMode.REQUIRED) LocalDate date) {
    }
}
