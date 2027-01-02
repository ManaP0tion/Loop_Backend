package com.loop.loop_backend.Lineup.service;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Lineup.dto.LineupItemResponse;
import com.loop.loop_backend.Lineup.dto.LineupAddRequest;
import com.loop.loop_backend.Lineup.dto.LineupPatchRequests.Direction;
import com.loop.loop_backend.Lineup.dto.LineupResponse;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.Setlist.service.SetlistDataGuard;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ConstraintViolations;
import com.loop.loop_backend.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 라인업 관리(AD-04, BE-13)와 유저용 조회(BE-14).
 * 관리자 변경은 모두 즉시 저장되고, 화면을 다시 그리기 쉽게 항상 공연의 라인업 전체를 돌려준다.
 * 라인업 항목 = 페스티벌의 출연 정보(Performance). lineupId는 performanceId와 같다.
 * 출연일은 공연 일정 id로 받는다. 이 공연의 일정이 아니면 400(INVALID_CONCERT_SCHEDULE), 페스티벌 여부는 Performance가 검사한다(400).
 * 셋리스트·투표가 붙은 항목은 삭제·셋리 투표 대상에서 빼기(헤드라이너 해제·셋리 투표 끄기)를 막는다(409).
 * 셋리 투표 대상 = 헤드라이너(자동 포함) + 셋리 투표를 켠 아티스트, 공연당 최대 3명 - 유저 화면의 셋리 투표 칩 수와 같다.
 */
@Service
@RequiredArgsConstructor
public class LineupService {

    static final int MAX_SETLIST_VOTE_ARTISTS = 3;

    /** 셋리 투표 칩 순서: 헤드라이너 먼저, 그다음 노출 순서. */
    private static final Comparator<LineupItemResponse> SETLIST_VOTE_ORDER =
            Comparator.comparing((LineupItemResponse item) -> !item.headliner())
                    .thenComparingInt(LineupItemResponse::displayOrder);

    private final PerformanceRepository performanceRepository;
    private final ConcertRepository concertRepository;
    private final ArtistRepository artistRepository;
    private final SetlistDataGuard setlistDataGuard;

    /**
     * 유저용 라인업(비로그인 열람). 비공개(오픈 예정) 공연은 상세와 같이 403.
     * 라인업이 일부만 등록됐거나 없어도 정상 응답(NO.50), 공연이 끝난 뒤에도 그대로 보인다.
     */
    @Transactional(readOnly = true)
    public LineupResponse publicLineup(Long concertId) {
        Concert concert = findConcert(concertId);
        if (!concert.isPublished()) {
            throw new BusinessException(ErrorCode.CONCERT_NOT_OPEN);
        }
        if (!concert.isFestival()) {
            return new LineupResponse(List.of(), List.of(), List.of());
        }
        List<LineupResponse.Day> days = concert.getSchedules().stream()
                .map(s -> new LineupResponse.Day(s.getId(), concert.dayOf(s), s.getDate()))
                .toList();
        List<LineupItemResponse> artists = currentList(concertId);
        List<LineupResponse.SetlistVoteArtist> setlistVoteArtists = artists.stream()
                .filter(LineupItemResponse::setlistVoteEnabled)
                .sorted(SETLIST_VOTE_ORDER)
                .limit(MAX_SETLIST_VOTE_ARTISTS) // 규칙 전 데이터로 3명을 넘어도 칩은 3개까지
                .map(LineupResponse.SetlistVoteArtist::from)
                .toList();
        return new LineupResponse(days, setlistVoteArtists, artists);
    }

    @Transactional(readOnly = true)
    public List<LineupItemResponse> list(Long concertId) {
        findConcert(concertId);
        return currentList(concertId);
    }

    /**
     * DB 선택(artistIds) 또는 직접 입력(name) 중 하나. 공연에 이미 있는 아티스트면 출연일만 늘리고(셋리스트·투표는 아티스트당 하나),
     * 새 아티스트는 요청 순서대로 맨 뒤에 붙는다.
     */
    @Transactional
    public List<LineupItemResponse> add(Long concertId, LineupAddRequest req) {
        Concert concert = findConcert(concertId);
        ConcertSchedule schedule = scheduleOf(concert, req.scheduleId());
        List<Artist> artists = artistsToAdd(req);
        Map<Long, Performance> existing = new HashMap<>();
        for (Artist artist : artists) {
            performanceRepository.findByConcertIdAndArtistId(concertId, artist.getId())
                    .ifPresent(p -> existing.put(artist.getId(), p));
        }

        // 하나라도 그날에 이미 있으면 아무것도 넣지 않는다
        for (Performance performance : existing.values()) {
            if (performance.hasSchedule(schedule.getId())) {
                throw new BusinessException(ErrorCode.DUPLICATE_LINEUP);
            }
        }
        int order = performanceRepository.findMaxDisplayOrder(concertId);
        for (Artist artist : artists) {
            Performance performance = existing.get(artist.getId());
            if (performance != null) {
                performance.addSchedule(schedule);
            } else {
                performanceRepository.save(Performance.builder()
                        .concert(concert).artist(artist).schedule(schedule).displayOrder(++order)
                        .build());
            }
        }
        flushSchedulesStillThere();
        return currentList(concertId);
    }

    /** 출연 일정 통째 교체. 빈 목록은 400(Performance), 이 공연의 일정이 아닌 id는 400. 셋리스트·투표는 그대로 남는다. */
    @Transactional
    public List<LineupItemResponse> replaceSchedules(Long concertId, Long lineupId, List<Long> scheduleIds) {
        Performance lineup = findLineup(concertId, lineupId);
        Concert concert = lineup.getConcert();
        lineup.replaceSchedules(scheduleIds.stream().distinct().map(id -> scheduleOf(concert, id)).toList());
        flushSchedulesStillThere();
        return currentList(concertId);
    }

    /** CSV 가져오기용: 공연에 등록된 날짜의 일정 id. 등록되지 않은 날짜면 400 - 다른 날에 붙이지 않는다. */
    @Transactional(readOnly = true)
    public Long scheduleIdOn(Long concertId, LocalDate date) {
        return findConcert(concertId).getSchedules().stream()
                .filter(s -> s.getDate().equals(date))
                .findFirst()
                .map(ConcertSchedule::getId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_CONCERT_SCHEDULE));
    }

    @Transactional
    public List<LineupItemResponse> delete(Long concertId, Long lineupId) {
        Performance lineup = findLineup(concertId, lineupId);
        setlistDataGuard.requireNone(lineup.getId());
        performanceRepository.delete(lineup);
        performanceRepository.flush();
        return currentList(concertId);
    }

    /** 바로 앞/뒤 항목과 노출 순서를 맞바꾼다. 맨 앞 UP·맨 뒤 DOWN은 변화 없음. */
    @Transactional
    public List<LineupItemResponse> move(Long concertId, Long lineupId, Direction direction) {
        findConcert(concertId);
        List<Performance> lineups = performanceRepository.findByConcertIdOrderByDisplayOrderAsc(concertId);
        int index = indexOf(lineups, lineupId);
        int neighbor = direction == Direction.UP ? index - 1 : index + 1;
        if (neighbor >= 0 && neighbor < lineups.size()) {
            lineups.get(index).swapOrderWith(lineups.get(neighbor));
        }
        performanceRepository.flush();
        return currentList(concertId);
    }

    /**
     * 드래그 정렬: 받은 순서대로 노출 순서를 1부터 다시 매긴다.
     * 공연의 항목 전체와 정확히 같은 집합이 아니면(누락·중복·다른 공연 항목) 400 - 그 사이 다른 관리자가 추가·삭제한 경우도 여기서 걸린다.
     */
    @Transactional
    public List<LineupItemResponse> reorder(Long concertId, List<Long> lineupIds) {
        findConcert(concertId);
        Map<Long, Performance> byId = performanceRepository.findByConcertIdOrderByDisplayOrderAsc(concertId).stream()
                .collect(Collectors.toMap(Performance::getId, Function.identity()));
        if (lineupIds.size() != byId.size() || !byId.keySet().equals(new HashSet<>(lineupIds))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        for (int i = 0; i < lineupIds.size(); i++) {
            byId.get(lineupIds.get(i)).changeDisplayOrder(i + 1);
        }
        performanceRepository.flush();
        return currentList(concertId);
    }

    /**
     * 헤드라이너는 셋리 투표 대상에 자동으로 들어간다.
     * - 지정: 새로 대상이 되면 셋리 투표 대상 합계가 3명을 넘는지 본다(400). 이미 셋리 투표를 켠 아티스트는 인원이 그대로라 통과.
     * - 해제: 셋리 투표를 따로 켜 두지 않았으면 대상에서 빠지므로 셋리스트·투표가 없을 때만(409).
     */
    @Transactional
    public List<LineupItemResponse> changeHeadliner(Long concertId, Long lineupId, boolean headliner) {
        Performance lineup = findLineup(concertId, lineupId);
        if (headliner) {
            requireSetlistVoteSlot(concertId, lineup);
        } else if (lineup.isHeadliner() && !lineup.isSetlistVoteEnabled()) {
            setlistDataGuard.requireNone(lineup.getId());
        }
        lineup.changeHeadliner(headliner);
        return currentList(concertId);
    }

    /**
     * 셋리 투표 켜기/끄기(헤드라이너가 아닌 아티스트용). 켜면 셋리 투표 대상 합계 최대 3명(400),
     * 끄면 셋리스트·투표가 없을 때만(409). 헤드라이너 끄기·페스티벌 아님은 Performance가 400.
     */
    @Transactional
    public List<LineupItemResponse> changeSetlistVote(Long concertId, Long lineupId, boolean enabled) {
        Performance lineup = findLineup(concertId, lineupId);
        if (enabled) {
            requireSetlistVoteSlot(concertId, lineup);
        } else if (lineup.isSetlistVoteEnabled() && !lineup.isHeadliner()) {
            setlistDataGuard.requireNone(lineup.getId());
        }
        lineup.changeSetlistVoteEnabled(enabled);
        return currentList(concertId);
    }

    /** 예상 곡 수(n). 셋리 투표 대상이 아니면 셋리스트를 운영하지 않으므로 400. null이면 비움(기본 20곡). */
    @Transactional
    public List<LineupItemResponse> changeExpectedSongCount(Long concertId, Long lineupId, Integer expectedSongCount) {
        Performance lineup = findLineup(concertId, lineupId);
        if (!lineup.isSetlistTarget()) {
            throw new IllegalArgumentException("예상 곡 수는 셋리 투표 대상에만 정한다");
        }
        lineup.changeExpectedSongCount(expectedSongCount);
        return currentList(concertId);
    }

    /**
     * 동행 프로필 '꼭 보고 싶은 무대' 검증(NO.27). 고른 라인업 항목이 모두 이 공연 소속이고 그날(관람 일정)에 출연해야 한다.
     * 아무것도 안 골랐으면 통과(미선택 허용). 다른 날·다른 공연·없는 항목이 섞이면 400.
     */
    @Transactional(readOnly = true)
    public void validateStages(Long concertId, Long scheduleId, List<Long> lineupIds) {
        if (lineupIds == null || lineupIds.isEmpty()) return;
        List<Long> ids = lineupIds.stream().distinct().toList();
        if (performanceRepository.countByIdInAndConcertIdAndScheduleId(ids, concertId, scheduleId) != ids.size()) {
            throw new IllegalArgumentException("이 공연·관람일 라인업에 없는 무대가 있다");
        }
    }

    /** 이 공연의 일정. 다른 공연의 일정·없는 일정(날짜 미정 포함)이면 400. */
    private static ConcertSchedule scheduleOf(Concert concert, Long scheduleId) {
        return concert.findSchedule(scheduleId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_CONCERT_SCHEDULE));
    }

    /** 확인한 일정이 그사이 지워졌으면 연결 INSERT가 FK에 걸린다 - 고른 일정이 없다는 400으로 응답한다. */
    private void flushSchedulesStillThere() {
        try {
            performanceRepository.flush();
        } catch (DataIntegrityViolationException e) {
            if (ConstraintViolations.violated(e, Performance.FK_SCHEDULE)) {
                throw new BusinessException(ErrorCode.INVALID_CONCERT_SCHEDULE);
            }
            throw e;
        }
    }

    private List<Artist> artistsToAdd(LineupAddRequest req) {
        boolean bySelect = req.artistIds() != null && !req.artistIds().isEmpty();
        boolean byInput = req.name() != null && !req.name().isBlank();
        if (bySelect == byInput) {
            throw new IllegalArgumentException("artistIds와 name 중 하나만 보내야 한다");
        }
        if (byInput) {
            // 직접 입력한 아티스트는 아티스트 DB에도 남아 다음 페스티벌부터 DB 선택으로 고를 수 있다
            return List.of(artistRepository.save(Artist.builder()
                    .name(req.name().trim())
                    .imageUrl(blankToNull(req.imageUrl()))
                    .nationality(req.nationality())
                    .build()));
        }
        List<Long> ids = req.artistIds().stream().distinct().toList();
        Map<Long, Artist> found = artistRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Artist::getId, Function.identity()));
        if (found.size() != ids.size()) {
            throw new BusinessException(ErrorCode.ARTIST_NOT_FOUND);
        }
        return ids.stream().map(found::get).toList();
    }

    /** 이 항목이 새로 셋리 투표 대상이 될 때 공연의 대상이 이미 3명이면 400. 이미 대상이면 인원이 그대로라 통과. */
    private void requireSetlistVoteSlot(Long concertId, Performance lineup) {
        if (lineup.isSetlistTarget()) return;
        long targets = performanceRepository.findByConcertId(concertId).stream()
                .filter(Performance::isSetlistTarget).count();
        if (targets >= MAX_SETLIST_VOTE_ARTISTS) {
            throw new IllegalArgumentException("셋리 투표 대상은 헤드라이너 포함 최대 " + MAX_SETLIST_VOTE_ARTISTS
                    + "명이다. 다른 아티스트의 셋리 투표를 먼저 끈다");
        }
    }

    private List<LineupItemResponse> currentList(Long concertId) {
        return performanceRepository.findByConcertIdOrderByDisplayOrderAsc(concertId).stream()
                .map(LineupItemResponse::from)
                .toList();
    }

    private Concert findConcert(Long concertId) {
        return concertRepository.findById(concertId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CONCERT_NOT_FOUND));
    }

    /** 경로의 공연에 속한 항목만 찾는다 - 다른 공연의 lineupId면 404. */
    private Performance findLineup(Long concertId, Long lineupId) {
        findConcert(concertId);
        return performanceRepository.findById(lineupId)
                .filter(l -> l.getConcert().getId().equals(concertId))
                .orElseThrow(() -> new BusinessException(ErrorCode.LINEUP_NOT_FOUND));
    }

    private static int indexOf(List<Performance> lineups, Long lineupId) {
        for (int i = 0; i < lineups.size(); i++) {
            if (lineups.get(i).getId().equals(lineupId)) return i;
        }
        throw new BusinessException(ErrorCode.LINEUP_NOT_FOUND);
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
