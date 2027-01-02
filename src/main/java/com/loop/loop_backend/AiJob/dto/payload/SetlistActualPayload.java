package com.loop.loop_backend.AiJob.dto.payload;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.loop.loop_backend.Concert.domain.ConcertCategory;

import java.time.LocalDate;
import java.util.List;

/**
 * SETLIST_ACTUAL payload = AI 서버 셋리스트 요청 본문. 출연 정보(performance) 하나 = 아티스트 한 명의 셋리스트.
 * 단독 공연은 공연 기간, 페스티벌은 그 아티스트가 출연하는 날짜(첫 출연일 ~ 마지막 출연일)를 startDate·endDate에 넣는다.
 * showDates: 실제로 검색할 공연 날짜 목록 - 단독 공연은 공연의 모든 일정, 페스티벌은 그 아티스트의 출연 일정(날짜순).
 * 출연일이 이어지지 않으면 startDate~endDate 사이에 그 아티스트가 나오지 않는 날이 있으므로, 워커는 showDates로 검색해야 한다.
 * 목록 필드는 null 대신 빈 목록, 날짜는 yyyy-MM-dd 문자열(약속).
 */
public record SetlistActualPayload(
        Long concertId,
        ConcertCategory category,
        String title,                  // 페스티벌이면 페스티벌명
        List<String> titleAliases,     // 한글 별칭이 앞에 오도록 정렬된 목록. AI가 첫 값을 한국어 공연명으로 검색어에 쓴다
        AiArtistPayload artist,        // 그 출연 정보의 아티스트(페스티벌이면 셋리 투표 대상)
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate startDate,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate endDate,
        String venueName,
        Integer expectedSongCount,     // 출연 정보의 예상 곡 수. 없으면 null
        List<AiSongPayload> songs,     // 그 아티스트의 곡 전체(삭제된 곡 제외). 비어 있으면 AI는 제목만 준다
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") List<LocalDate> showDates
) {
    public SetlistActualPayload {
        titleAliases = titleAliases == null ? List.of() : List.copyOf(titleAliases);
        songs = songs == null ? List.of() : List.copyOf(songs);
        showDates = showDates == null ? List.of() : List.copyOf(showDates);
    }
}
