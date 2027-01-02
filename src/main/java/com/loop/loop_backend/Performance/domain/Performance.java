package com.loop.loop_backend.Performance.domain;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 공연의 아티스트별 출연 정보. 셋리스트·투표가 여기에 붙는다.
 * - 페스티벌: 라인업 한 항목(AD-04). 페스티벌 페이지 라인업과 동행 '꼭 보고 싶은 무대'의 원본.
 *   셋리스트·투표 대상은 헤드라이너(자동 포함)와 관리자가 셋리 투표를 켠 아티스트, 합쳐서 최대 3명(LineupService가 검사).
 * - 단독 공연: 공연 아티스트로 1건(헤드라이너). 관리자가 따로 만들지 않고 PerformanceSync가 Concert.artist에 맞춘다.
 *   출연 일정에 연결하지 않는다 - 단독 공연은 공연 일정 전체가 출연일이다(날짜 미정이어도 만들어진다).
 * 이름·이미지는 Artist 값을 그대로 쓴다. 공연당 아티스트 1건 - 여러 날에 나와도 셋리스트·투표는 아티스트당 하나다(PM 확정).
 * 페스티벌 출연일은 DAY 번호가 아니라 공연 일정(ConcertSchedule)을 가리킨다(performance_schedules).
 * 가운데 날짜가 추가돼 DAY 번호가 밀려도 출연 날짜는 그대로다. DAY 번호는 Concert.dayOf로 그때그때 계산한다.
 * 출연 중인 일정은 지울 수 없다(서비스 409 + DB FK RESTRICT).
 */
@Entity
@Table(name = "performances",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_performance_concert_artist",
                columnNames = {"concert_id", "artist_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Performance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "concert_id")
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Concert concert;

    // 아티스트를 지우면 출연 정보에서도 빠진다(Concert.artist와 같은 규칙)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "artist_id")
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Artist artist;

    /**
     * 출연 일정(페스티벌만). 같은 공연의 일정만 들어간다. 페스티벌 라인업은 1개 이상, 단독 공연은 비어 있다.
     * 헤드라이너는 출연한 모든 날에서 헤드라이너다.
     * FK: 출연 정보가 지워지면 연결도 지워지고(DB CASCADE - 아티스트 삭제 연쇄 포함),
     * 일정은 연결이 남아 있으면 지울 수 없다(RESTRICT - 이름으로 409를 구분한다).
     */
    @ManyToMany
    @JoinTable(name = "performance_schedules",
            joinColumns = @JoinColumn(name = "performance_id",
                    foreignKey = @ForeignKey(name = "fk_performance_schedule_performance")),
            inverseJoinColumns = @JoinColumn(name = "schedule_id",
                    foreignKey = @ForeignKey(name = FK_SCHEDULE)))
    @OnDelete(action = OnDeleteAction.CASCADE)
    @BatchSize(size = 100) // 여러 출연 정보의 출연 날짜를 읽는 목록(지난 셋리스트 등)에서 한 번에 묶어 읽는다
    private Set<ConcertSchedule> schedules = new HashSet<>();

    /** performance_schedules → concert_schedules FK 이름. 일정 삭제가 이 제약에 걸리면 라인업 409로 바꾼다. */
    public static final String FK_SCHEDULE = "fk_performance_schedule_schedule";

    // DAY당 개수 제한 없음
    @Column(name = "headliner", nullable = false)
    private boolean headliner;

    /**
     * 관리자가 켠 셋리 투표(페스티벌의 셋리 투표 대상이 아닌 아티스트용). 헤드라이너는 이 값과 관계없이 셋리 투표 대상이라
     * 화면에 내려줄 때는 isSetlistTarget()을 쓴다. 헤드라이너를 해제하면 이 값이 남아 있을 때만 대상으로 남는다.
     */
    @Column(name = "setlist_vote_enabled", nullable = false, columnDefinition = "boolean default false")
    private boolean setlistVoteEnabled;

    // 전체 탭 노출 순서. 새 항목은 맨 뒤
    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    /**
     * 예상 곡 수 기본값(내한 5곡, 페스티벌 20곡). 내한(단독)은 출연 정보를 만들 때, 페스티벌은 셋리 투표 대상이 될 때(헤드라이너 지정·셋리 투표 켜기)
     * 비어 있으면 넣는다. 관리자가 값을 주면 그 값으로 바뀐다.
     */
    private static final int DEFAULT_SOLO_SONG_COUNT = 5;
    private static final int DEFAULT_FESTIVAL_SONG_COUNT = 20;

    /**
     * 예상 곡 수(n). 셋리스트 운영 기준(최대 선택 곡 수, 하이라이트 개수, 적중률 상위 n곡).
     * 만들 때(단독)·셋리 투표 대상이 될 때(페스티벌) 기본값을 저장해 어드민 화면과 실제 동작이 같게 한다.
     * null은 이 규칙 전에 만든 출연 정보나 관리자가 비운 값 - 셋리스트는 같은 기본값을 쓴다(SetlistRules).
     */
    @Column(name = "expected_song_count")
    private Integer expectedSongCount;

    /** 페스티벌 라인업 항목. 규칙 위반은 IllegalArgumentException → GlobalExceptionHandler가 400(INVALID_INPUT)으로 응답한다(Concert와 동일). */
    @Builder
    private Performance(Concert concert, Artist artist, ConcertSchedule schedule, int displayOrder) {
        if (!concert.isFestival()) {
            throw new IllegalArgumentException("라인업은 페스티벌에만 등록할 수 있다");
        }
        this.concert = concert;
        this.artist = artist;
        this.schedules.add(ownSchedule(schedule));
        this.displayOrder = displayOrder;
    }

    /** 단독 공연의 출연 정보(공연당 1건). */
    public static Performance solo(Concert concert, Artist artist) {
        if (concert.isFestival()) {
            throw new IllegalArgumentException("페스티벌 출연 정보는 라인업으로 등록한다");
        }
        Performance p = new Performance();
        p.concert = concert;
        p.artist = artist;
        p.headliner = true;
        p.displayOrder = 1;
        p.expectedSongCount = p.defaultSongCount();
        return p;
    }

    /** 셋리스트·투표 대상: 단독 공연은 항상, 페스티벌은 헤드라이너이거나 셋리 투표를 켠 아티스트. */
    public boolean isSetlistTarget() {
        return !concert.isFestival() || headliner || setlistVoteEnabled;
    }

    /** 출연 일정(읽기 전용). 바꾸려면 addSchedule·replaceSchedules를 쓴다. */
    public Set<ConcertSchedule> getSchedules() {
        return Collections.unmodifiableSet(schedules);
    }

    public boolean hasSchedule(Long scheduleId) {
        return schedules.stream().anyMatch(s -> s.getId() != null && s.getId().equals(scheduleId));
    }

    /** 출연 일정 추가(라인업에 같은 아티스트를 다른 날로 추가할 때). 이미 있는 날인지는 호출한 쪽이 먼저 본다(409). */
    public void addSchedule(ConcertSchedule schedule) {
        requireLineup();
        schedules.add(ownSchedule(schedule));
    }

    /** 출연 일정을 통째로 바꾼다. 빈 목록은 400 - 출연을 없애려면 출연 정보를 지운다. */
    public void replaceSchedules(Collection<ConcertSchedule> newSchedules) {
        requireLineup();
        if (newSchedules == null || newSchedules.isEmpty()) {
            throw new IllegalArgumentException("출연 일정은 1개 이상이어야 한다");
        }
        Set<ConcertSchedule> valid = new HashSet<>();
        for (ConcertSchedule schedule : newSchedules) valid.add(ownSchedule(schedule));
        schedules.clear();
        schedules.addAll(valid);
    }

    /** 출연일의 DAY 번호(오름차순). 표시용 - 공연 일정 목록에서 계산한다(Concert.dayOf). 단독 공연은 빈 목록. */
    public List<Integer> dayNumbers() {
        return schedules.stream().map(concert::dayOf).sorted().toList();
    }

    /** 출연 날짜(오름차순). 단독 공연은 빈 목록 - 공연 일정 전체가 출연일이다. */
    public List<LocalDate> showDates() {
        return schedules.stream().map(ConcertSchedule::getDate).sorted().toList();
    }

    private void requireLineup() {
        if (!concert.isFestival()) {
            throw new IllegalArgumentException("단독 공연 출연 정보는 일정에 연결하지 않는다");
        }
    }

    /** 같은 공연의 일정만 받는다. 서비스가 공연에서 찾아 넘기지만, 다른 공연의 일정이 섞이지 않게 한 번 더 막는다. */
    private ConcertSchedule ownSchedule(ConcertSchedule schedule) {
        if (schedule == null) throw new IllegalArgumentException("출연 일정은 비울 수 없다");
        if (concert.findSchedule(schedule.getId()).isEmpty()) {
            throw new IllegalArgumentException("이 공연의 일정이 아니다");
        }
        return schedule;
    }

    /** 헤드라이너로 지정할 때 예상 곡 수가 비어 있으면 기본값을 넣는다. 해제해도 값은 남긴다(다시 지정하면 그대로 쓴다). */
    public void changeHeadliner(boolean headliner) {
        this.headliner = headliner;
        if (headliner) fillDefaultSongCount();
    }

    /**
     * 셋리 투표 켜기/끄기(페스티벌 라인업). 헤드라이너는 항상 대상이라 끌 수 없다(400).
     * 켤 때 예상 곡 수가 비어 있으면 기본값을 넣고, 꺼도 값은 남긴다. 인원 제한·셋리스트 데이터 검사는 LineupService가 한다.
     */
    public void changeSetlistVoteEnabled(boolean enabled) {
        if (!concert.isFestival()) {
            throw new IllegalArgumentException("셋리 투표는 페스티벌 라인업에서만 정한다");
        }
        if (!enabled && headliner) {
            throw new IllegalArgumentException("헤드라이너는 항상 셋리 투표 대상이다");
        }
        this.setlistVoteEnabled = enabled;
        if (enabled) fillDefaultSongCount();
    }

    private void fillDefaultSongCount() {
        if (expectedSongCount == null) {
            expectedSongCount = defaultSongCount();
        }
    }

    /** 공연 형태별 예상 곡 수 기본값. */
    public int defaultSongCount() {
        return concert.isFestival() ? DEFAULT_FESTIVAL_SONG_COUNT : DEFAULT_SOLO_SONG_COUNT;
    }

    /** 단독 공연 아티스트 교체용. 페스티벌 라인업은 항목을 지우고 다시 추가한다. */
    public void changeArtist(Artist artist) {
        this.artist = artist;
    }

    /** 1 이상, null이면 비움(기본값 사용). */
    public void changeExpectedSongCount(Integer expectedSongCount) {
        if (expectedSongCount != null && expectedSongCount < 1) {
            throw new IllegalArgumentException("예상 곡 수는 1 이상");
        }
        this.expectedSongCount = expectedSongCount;
    }

    /** 순서 한 칸 이동: 인접 항목과 노출 순서를 맞바꾼다. */
    public void changeDisplayOrder(int displayOrder) {
        this.displayOrder = displayOrder;
    }

    public void swapOrderWith(Performance other) {
        int mine = this.displayOrder;
        this.displayOrder = other.displayOrder;
        other.displayOrder = mine;
    }
}
