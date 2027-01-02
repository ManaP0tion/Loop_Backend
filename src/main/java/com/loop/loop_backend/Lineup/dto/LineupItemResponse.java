package com.loop.loop_backend.Lineup.dto;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.Performance.domain.Performance;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Comparator;
import java.util.List;

@Schema(description = "라인업 항목(관리자·유저 공용). 목록은 노출 순서(displayOrder)대로 나온다. " +
        "셋리 투표 대상(setlistVoteEnabled=true)은 lineupId를 셋리스트 API의 performanceId로 쓴다")
public record LineupItemResponse(
        @Schema(description = "라인업 항목 PK = 출연 정보 PK(performanceId)", requiredMode = Schema.RequiredMode.REQUIRED) Long lineupId,
        @Schema(description = "아티스트 PK", requiredMode = Schema.RequiredMode.REQUIRED) Long artistId,
        @Schema(description = "아티스트 이름", requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(description = "아티스트 한글 이름", types = {"string", "null"}) String nameKo,
        @Schema(description = "아티스트 이미지 URL", types = {"string", "null"}) String imageUrl,
        @Schema(description = "아티스트 국적(JP 일본, KR 국내, OVERSEAS 해외). 미입력이면 null", example = "JP",
                types = {"string", "null"}) Nationality nationality,
        @Schema(description = "출연 DAY 번호 목록(1부터, 오름차순). 표시용 - 공연 일정의 날짜순으로 계산하므로 일정이 추가되면 바뀔 수 있다. " +
                "같은 아티스트가 여러 날에 나와도 항목은 하나다",
                example = "[2, 3]", requiredMode = Schema.RequiredMode.REQUIRED) List<Integer> days,
        @Schema(description = "출연 일정 id 목록(날짜순). 출연일을 바꿀 때(PUT /{lineupId}/days) 이 값을 보낸다",
                example = "[102, 103]", requiredMode = Schema.RequiredMode.REQUIRED) List<Long> scheduleIds,
        @Schema(description = "헤드라이너 여부. 출연한 모든 DAY에서 헤드라이너로 표시한다", requiredMode = Schema.RequiredMode.REQUIRED) boolean headliner,
        @Schema(description = "셋리 투표 대상 여부. 헤드라이너는 항상 true, 아니면 관리자가 셋리 투표를 켰을 때 true. " +
                "true면 셋리스트·투표 API를 이 lineupId로 쓸 수 있다", requiredMode = Schema.RequiredMode.REQUIRED) boolean setlistVoteEnabled,
        @Schema(description = "전체 탭 노출 순서", requiredMode = Schema.RequiredMode.REQUIRED) int displayOrder,
        @Schema(description = "예상 곡 수(셋리 투표 대상의 셋리스트 기준). 미입력이면 null - 셋리스트에서 20곡으로 처리",
                types = {"integer", "null"}) Integer expectedSongCount
) {
    public static LineupItemResponse from(Performance lineup) {
        Artist artist = lineup.getArtist();
        return new LineupItemResponse(lineup.getId(), artist.getId(), artist.getName(), artist.getNameKo(),
                artist.getImageUrl(), artist.getNationality(), lineup.dayNumbers(), scheduleIds(lineup),
                lineup.isHeadliner(), lineup.isSetlistTarget(),
                lineup.getDisplayOrder(),
                lineup.getExpectedSongCount());
    }

    private static List<Long> scheduleIds(Performance lineup) {
        return lineup.getSchedules().stream()
                .sorted(Comparator.comparing(ConcertSchedule::getDate))
                .map(ConcertSchedule::getId)
                .toList();
    }
}
