package com.loop.loop_backend.Setlist.dto;

import com.loop.loop_backend.Setlist.domain.HitGrade;
import com.loop.loop_backend.Setlist.repository.SetlistSong;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 공연 후 결과(NO.60·61·62·68). 적중률 = 맞힌 곡 수 ÷ 투표한 곡 수(같은 곡 중복 연주는 1회, 순서·앵코르 무시).
 * 실제 셋리스트가 아직 없으면 ready=false - 적중률·셋리스트 두 섹션 모두 대기 문구.
 */
@Schema(description = "예상 셋리스트 결과. ready=false면 나머지는 null·빈 목록")
public record SetlistResultResponse(

        @Schema(description = "실제 셋리스트 저장 여부. false면 대기 문구", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean ready,

        @Schema(description = "참여자 수", requiredMode = Schema.RequiredMode.REQUIRED)
        long participantCount,

        @Schema(description = "팬 적중률: 득표 상위 n곡 중 실제로 나온 곡의 비율. 투표가 없으면 0/0, 0%", types = {"object", "null"})
        HitRate overall,

        @Schema(description = "전체 평균: 투표자 개인 적중률의 평균(%). 투표자가 없으면 null", example = "48",
                types = {"integer", "null"})
        Integer averagePercent,

        @Schema(description = "내 적중률. 비로그인·미투표면 null(팬 적중률로 대체해 보여준다)", types = {"object", "null"})
        HitRate mine,

        @Schema(description = "내 적중률 순위: 상위 n%(나보다 적중률이 높은 참여자 수 + 1 ÷ 참여자 수, 올림). mine이 null이면 null",
                example = "12", types = {"integer", "null"})
        Integer myTopPercent,

        @Schema(description = "실제 셋리스트(공연 순서대로)", requiredMode = Schema.RequiredMode.REQUIRED)
        List<ResultSong> songs,

        @Schema(description = "예상했지만 나오지 않은 곡(득표순). 내 기준이면 mine=true, 팬 기준이면 fanPredicted=true만 골라 쓴다",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<MissedSong> missedSongs
) {

    public static SetlistResultResponse waiting(long participantCount) {
        return new SetlistResultResponse(false, participantCount, null, null, null, null, List.of(), List.of());
    }

    @Schema(description = "적중률")
    public record HitRate(
            @Schema(description = "맞힌 곡 수 k", requiredMode = Schema.RequiredMode.REQUIRED) int hitCount,
            @Schema(description = "분모 N: 내 적중률은 내가 투표한 곡 수, 팬 적중률은 팬 예상 곡 수(득표 상위 n곡), 페스티벌 합산은 실제 셋리스트 곡 수 합(중복 연주는 1회)", requiredMode = Schema.RequiredMode.REQUIRED) int totalCount,
            @Schema(description = "적중률(%, 반올림)", example = "65", requiredMode = Schema.RequiredMode.REQUIRED) int percent,
            @Schema(description = "등급: LOW(0–49, 회색) / MID(50–69) / HIGH(70–84) / TOP(85–100)",
                    requiredMode = Schema.RequiredMode.REQUIRED) HitGrade grade
    ) {
        public static HitRate of(int hitCount, int totalCount) {
            int percent = totalCount == 0 ? 0 : (int) Math.round(hitCount * 100.0 / totalCount);
            return new HitRate(hitCount, totalCount, percent, HitGrade.of(percent));
        }

        /** 유저마다 분모가 달라 교차곱으로 비교한다(반올림한 percent로 비교하면 근소한 차이가 동점이 된다). */
        public boolean isHigherThan(HitRate other) {
            return (long) hitCount * other.totalCount > (long) other.hitCount * totalCount;
        }
    }

    @Schema(description = "실제 셋리스트 한 줄")
    public record ResultSong(
            @Schema(description = "공연 순서(1부터)", requiredMode = Schema.RequiredMode.REQUIRED) int position,
            @Schema(description = "곡 PK", requiredMode = Schema.RequiredMode.REQUIRED) Long songId,
            @Schema(description = "원제", requiredMode = Schema.RequiredMode.REQUIRED) String titleOriginal,
            @Schema(description = "한글 곡명", types = {"string", "null"}) String titleKo,
            @Schema(description = "앨범아트 URL", types = {"string", "null"}) String albumArtUrl,
            @Schema(description = "30초 미리듣기 음원 URL(.m4a, Apple CDN). 앱에서 바로 재생한다. null이면 재생 버튼 숨김",
                    types = {"string", "null"}) String previewUrl,
            @Schema(description = "팬 예상 곡(득표 상위 n곡) - 배경 표시", requiredMode = Schema.RequiredMode.REQUIRED) boolean fanPredicted,
            @Schema(description = "내 예상 곡 - 체크 표시(비로그인·미투표면 false)", requiredMode = Schema.RequiredMode.REQUIRED) boolean mine,
            @Schema(description = "아무도 예상하지 못한 곡(득표 0)", requiredMode = Schema.RequiredMode.REQUIRED) boolean unexpected,
            @Schema(description = "곡 데이터에서 삭제된 곡(결과에는 그대로 남는다)", requiredMode = Schema.RequiredMode.REQUIRED) boolean deleted
    ) {
        public static ResultSong of(int position, SetlistSong song, boolean fanPredicted, boolean mine, boolean unexpected) {
            return new ResultSong(position, song.songId(), song.titleOriginal(), song.titleKo(), song.albumArtUrl(), song.previewUrl(),
                    fanPredicted, mine, unexpected, song.deleted());
        }
    }

    @Schema(description = "예상했지만 나오지 않은 곡")
    public record MissedSong(
            @Schema(description = "곡 PK", requiredMode = Schema.RequiredMode.REQUIRED) Long songId,
            @Schema(description = "원제", requiredMode = Schema.RequiredMode.REQUIRED) String titleOriginal,
            @Schema(description = "한글 곡명", types = {"string", "null"}) String titleKo,
            @Schema(description = "앨범아트 URL", types = {"string", "null"}) String albumArtUrl,
            @Schema(description = "30초 미리듣기 음원 URL(.m4a, Apple CDN). 앱에서 바로 재생한다. null이면 재생 버튼 숨김",
                    types = {"string", "null"}) String previewUrl,
            @Schema(description = "득표 수", requiredMode = Schema.RequiredMode.REQUIRED) long votes,
            @Schema(description = "팬 예상 곡(득표 상위 n곡)", requiredMode = Schema.RequiredMode.REQUIRED) boolean fanPredicted,
            @Schema(description = "내가 고른 곡", requiredMode = Schema.RequiredMode.REQUIRED) boolean mine,
            @Schema(description = "곡 데이터에서 삭제된 곡(결과에는 그대로 남는다)", requiredMode = Schema.RequiredMode.REQUIRED) boolean deleted
    ) {
        public static MissedSong of(SetlistSong song, long votes, boolean fanPredicted, boolean mine) {
            return new MissedSong(song.songId(), song.titleOriginal(), song.titleKo(), song.albumArtUrl(), song.previewUrl(),
                    votes, fanPredicted, mine, song.deleted());
        }
    }
}
