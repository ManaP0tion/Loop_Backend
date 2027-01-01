package com.loop.loop_backend.Artist.service;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Artist.dto.ArtistRequestDto;
import com.loop.loop_backend.Artist.dto.ArtistResponseDto;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.Concert.service.ConcertDeletionService;
import com.loop.loop_backend.Song.Repository.SongRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.infra.itunes.ItunesArtist;
import com.loop.loop_backend.infra.itunes.ItunesClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ArtistServiceImpl implements ArtistService {

    private final ArtistRepository artistRepository;
    private final ItunesClient itunesClient;
    private final SongRepository songRepository;
    private final ConcertRepository concertRepository;
    private final ConcertDeletionService concertDeletionService;

    @Override
    @Transactional
    public ArtistResponseDto createArtist(ArtistRequestDto requestDto) {
        Artist artist = Artist.builder()
                .name(requestDto.getName())
                .baseName(requestDto.getBaseName())
                .nameKo(requestDto.getNameKo())
                .nameAlias(requestDto.getNameAlias())
                .imageUrl(requestDto.getImageUrl())
                .nationality(requestDto.getNationality())
                .build();
        return ArtistResponseDto.from(artistRepository.save(artist));
    }

    @Override
    @Transactional
    public ArtistResponseDto updateArtist(Long id, ArtistRequestDto requestDto) {
        Artist artist = findArtistOrThrow(id);
        artist.update(requestDto.getName(), requestDto.getBaseName(), requestDto.getNameKo(),
                requestDto.getNameAlias(), requestDto.getImageUrl(), requestDto.getNationality());
        return ArtistResponseDto.from(artist);
    }

    @Override
    @Transactional
    public void deleteArtist(Long id) {
        Artist artist = findArtistOrThrow(id);
        // 이 아티스트의 공연(내한 공연)은 어드민 공연 삭제와 같은 규칙으로 지운다 - 동행글·출연 정보를 먼저 지워야 일정 FK에 걸리지 않고,
        // 채팅방의 공연 id·수집 공연 표시도 같이 정리된다. DB CASCADE에 맡기면 일정을 참조하는 데이터 때문에 삭제가 실패한다.
        for (Concert concert : concertRepository.findByArtistId(id)) {
            concertDeletionService.delete(concert.getId());
        }
        // song.artist_id FK에는 ON DELETE CASCADE가 없어 곡을 먼저 지운다. 다른 공연(페스티벌 라인업)의 출연 정보·관심 아티스트는
        // DB CASCADE로 빠지고 그 공연은 남는다(출연 일정 연결도 CASCADE, 일정은 그대로)
        songRepository.hardDeleteAllByArtistId(id);
        artistRepository.delete(artist);
    }

    @Override
    public ArtistResponseDto getArtistById(Long id) {
        return ArtistResponseDto.from(findArtistOrThrow(id));
    }

    @Override
    public ArtistResponseDto getArtistByName(String name) {
        Artist artist = artistRepository.findByName(name)
                .orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
        return ArtistResponseDto.from(artist);
    }

    @Override
    public List<ArtistResponseDto> getAllArtists() {
        return artistRepository.findAll().stream()
                .map(ArtistResponseDto::from)
                .collect(Collectors.toList());
    }

    @Override
    public List<ArtistResponseDto> searchArtists(String query, Nationality nationality) {
        // 빈 검색어는 '이름 조건 없음'으로 본다 (LIKE '%%'가 우연히 전체를 돌려주는 데 기대지 않는다)
        String q = query == null || query.isBlank() ? null : query.trim();
        return artistRepository.search(q, nationality).stream()
                .map(ArtistResponseDto::from)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional
    public ArtistResponseDto linkItunes(Long id, Long itunesArtistId) {
        Artist artist = findArtistOrThrow(id);
        ItunesArtist itunesArtist = itunesClient.lookupArtist(itunesArtistId);
        artist.linkItunes(itunesArtist.artistId(), itunesArtist.artistLinkUrl(), itunesArtist.artistName());
        return ArtistResponseDto.from(artist);
    }

    private Artist findArtistOrThrow(Long id) {
        return artistRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
    }
}
