package com.loop.loop_backend.Setlist.service;

import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Performance.domain.Performance;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.Setlist.domain.Setlist;
import com.loop.loop_backend.Setlist.domain.SetlistType;
import com.loop.loop_backend.Setlist.dto.ConcertSetlistResultResponse;
import com.loop.loop_backend.Setlist.dto.SetlistResultResponse;
import com.loop.loop_backend.Setlist.dto.SetlistResultResponse.HitRate;
import com.loop.loop_backend.Setlist.dto.SetlistResultResponse.MissedSong;
import com.loop.loop_backend.Setlist.dto.SetlistResultResponse.ResultSong;
import com.loop.loop_backend.Setlist.repository.SetlistRepository;
import com.loop.loop_backend.Setlist.repository.SetlistSong;
import com.loop.loop_backend.Setlist.repository.SetlistVoteRepository;
import com.loop.loop_backend.Setlist.repository.SongVoteCount;
import com.loop.loop_backend.Setlist.repository.VoteSongRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 적중률 산출·공연 후 결과(NO.60~62, 68). 출연 정보(단독 공연·페스티벌 셋리 투표 대상) 단위다.
 * 결과는 저장하지 않고 조회할 때 계산한다 - 실제 셋리스트를 고치면 다음 조회부터 바로 재산출된 값이 나온다.
 * 곡이 공연 뒤 삭제돼도 결과는 그대로다(F-2): 실제 셋리스트·투표 곡을 삭제 여부와 관계없이 읽는다.
 * ponytail: 출연 정보 하나의 투표 전체를 읽어 계산. 투표가 수만 건이 되면 실제 셋리스트 저장 시점에 결과를 스냅샷 테이블로.
 */
@Service
@RequiredArgsConstructor
public class SetlistResultService {

    private final SetlistRepository setlistRepository;
    private final SetlistVoteRepository voteRepository;
    private final PerformanceRepository performanceRepository;

    @Transactional(readOnly = true)
    public SetlistResultResponse result(Long concertId, Long performanceId, Long userId) {
        Performance performance = SetlistRules.findPerformance(performanceRepository, concertId, performanceId);
        SetlistRules.requirePublished(performance.getConcert());
        long participants = voteRepository.countByPerformanceId(performanceId);
        Setlist actualSetlist = performance.isSetlistTarget()
                ? setlistRepository.findByPerformanceIdAndType(performanceId, SetlistType.ACTUAL).orElse(null)
                : null;
        List<SetlistSong> actualSongs = actualSetlist == null ? List.of()
                : setlistRepository.findSongsIncludingDeleted(List.of(actualSetlist.getId()))
                        .getOrDefault(actualSetlist.getId(), List.of());
        if (actualSongs.isEmpty()) {
            return SetlistResultResponse.waiting(participants);
        }

        // 실제로 연주된 곡(중복 연주 1회)
        Set<Long> actual = actualSongs.stream().map(SetlistSong::songId).collect(Collectors.toCollection(LinkedHashSet::new));

        List<SongVoteCount> counts = voteRepository.countVotesBySongIncludingDeleted(performanceId);
        Map<Long, Long> votesBySong = counts.stream()
                .collect(Collectors.toMap(SongVoteCount::songId, SongVoteCount::votes));
        Set<Long> fanTop = counts.stream().limit(SetlistRules.expectedSongCount(performance))
                .map(SongVoteCount::songId).collect(Collectors.toSet());

        Map<Long, Set<Long>> songsByVote = voteRepository.findVoteSongsIncludingDeleted(performanceId).stream()
                .collect(Collectors.groupingBy(VoteSongRow::voteId,
                        Collectors.mapping(VoteSongRow::songId, Collectors.toSet())));
        Set<Long> mine = userId == null ? null : voteRepository.findByPerformanceIdAndUserId(performanceId, userId)
                .map(v -> songsByVote.get(v.getId()))
                .orElse(null);

        HitRate overall = rate(fanTop, actual);
        Integer average = songsByVote.isEmpty() ? null : (int) Math.round(songsByVote.values().stream()
                .mapToDouble(picks -> countHits(picks, actual) * 100.0 / picks.size())
                .average().orElseThrow());
        HitRate myRate = mine == null ? null : rate(mine, actual);
        // 상위 n% = (나보다 적중률이 높은 투표자 수 + 1) ÷ 참여자 수, 올림. 동점은 같은 순위
        Integer myTopPercent = myRate == null ? null : (int) Math.ceil(100.0 * (1 + songsByVote.values().stream()
                .filter(picks -> rate(picks, actual).isHigherThan(myRate)).count()) / participants);
        Set<Long> myPicks = mine == null ? Set.of() : mine;

        List<ResultSong> songs = new ArrayList<>();
        for (SetlistSong song : actualSongs) {
            songs.add(ResultSong.of(songs.size() + 1, song, fanTop.contains(song.songId()), myPicks.contains(song.songId()),
                    !votesBySong.containsKey(song.songId())));
        }

        List<SongVoteCount> missedCounts = counts.stream().filter(c -> !actual.contains(c.songId())).toList();
        Map<Long, SetlistSong> missedSongs = setlistRepository.findSongsByIdIncludingDeleted(
                missedCounts.stream().map(SongVoteCount::songId).toList());
        List<MissedSong> missed = missedCounts.stream()
                .map(c -> MissedSong.of(missedSongs.get(c.songId()), c.votes(), fanTop.contains(c.songId()),
                        myPicks.contains(c.songId())))
                .toList();

        return new SetlistResultResponse(true, participants, overall, average, myRate, myTopPercent, songs, missed);
    }

    /**
     * 공연 단위 내 적중률: 투표한 출연 정보들의 적중 곡 수 합 ÷ 곡 수 합. 곡 수는 페스티벌이면 실제 셋리스트 곡 수
     * (예: 8/12 + 7/13 → 15/25), 단독 공연이면 result와 같이 투표한 곡 수다.
     * 실제 셋리스트가 없는 출연 정보는 뺀다. 상위 n%는 result와 같은 식이다.
     * 공연이 없거나 셋리스트 대상 출연 정보가 없으면 대기(ready=false).
     */
    @Transactional(readOnly = true)
    public ConcertSetlistResultResponse concertResult(Long concertId, Long userId) {
        List<Performance> targets = performanceRepository.findByConcertId(concertId).stream()
                .filter(Performance::isSetlistTarget).toList();
        if (targets.isEmpty()) return ConcertSetlistResultResponse.waiting();
        SetlistRules.requirePublished(targets.get(0).getConcert());
        boolean festival = targets.get(0).getConcert().getCategory() == ConcertCategory.FESTIVAL;

        // 출연 정보 id → 실제 곡(중복 연주 1회)
        Map<Long, Long> performanceBySetlist = new HashMap<>();
        for (Performance p : targets) {
            setlistRepository.findByPerformanceIdAndType(p.getId(), SetlistType.ACTUAL)
                    .ifPresent(s -> performanceBySetlist.put(s.getId(), p.getId()));
        }
        Map<Long, Set<Long>> actualByPerformance = new HashMap<>();
        setlistRepository.findSongsIncludingDeleted(performanceBySetlist.keySet()).forEach((setlistId, songs) ->
                actualByPerformance.put(performanceBySetlist.get(setlistId),
                        songs.stream().map(SetlistSong::songId).collect(Collectors.toSet())));
        if (actualByPerformance.isEmpty()) return ConcertSetlistResultResponse.waiting();

        // 유저 → 출연 정보 → 고른 곡
        Map<Long, Map<Long, Set<Long>>> picksByUser = new HashMap<>();
        for (Object[] row : voteRepository.findUserSongRowsIncludingDeleted(actualByPerformance.keySet())) {
            picksByUser.computeIfAbsent(((Number) row[1]).longValue(), k -> new HashMap<>())
                    .computeIfAbsent(((Number) row[0]).longValue(), k -> new HashSet<>())
                    .add(((Number) row[2]).longValue());
        }
        Map<Long, HitRate> rates = new HashMap<>();
        picksByUser.forEach((user, picks) -> {
            int hits = 0, total = 0;
            for (Map.Entry<Long, Set<Long>> e : picks.entrySet()) {
                Set<Long> actual = actualByPerformance.get(e.getKey());
                hits += countHits(e.getValue(), actual);
                total += festival ? actual.size() : e.getValue().size();
            }
            rates.put(user, HitRate.of(hits, total));
        });

        HitRate mine = userId == null ? null : rates.get(userId);
        if (mine == null) return new ConcertSetlistResultResponse(true, null, null);
        long higher = rates.values().stream().filter(r -> r.isHigherThan(mine)).count();
        return new ConcertSetlistResultResponse(true, mine, (int) Math.ceil(100.0 * (1 + higher) / rates.size()));
    }

    /** 분모 = 고른 곡 수. */
    private static HitRate rate(Set<Long> picks, Set<Long> actual) {
        return HitRate.of(countHits(picks, actual), picks.size());
    }

    private static int countHits(Set<Long> picks, Set<Long> actual) {
        return (int) picks.stream().filter(actual::contains).count();
    }
}
