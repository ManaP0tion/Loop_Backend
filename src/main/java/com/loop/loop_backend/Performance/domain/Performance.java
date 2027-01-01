package com.loop.loop_backend.Performance.domain;

import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Concert.domain.Concert;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.SortNatural;

import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * 공연의 아티스트별 출연 정보. 셋리스트·투표가 여기에 붙는다.
 * - 페스티벌: 라인업 한 항목(AD-04). 페스티벌 페이지 라인업과 동행 '꼭 보고 싶은 무대'의 원본.
 *   셋리스트·투표 대상은 헤드라이너(자동 포함)와 관리자가 셋리 투표를 켠 아티스트, 합쳐서 최대 3명(LineupService가 검사).
 * - 단독 공연: 공연 아티스트로 1건(DAY 1, 헤드라이너). 관리자가 따로 만들지 않고 PerformanceSync가 Concert.artist에 맞춘다.
 * 이름·이미지는 Artist 값을 그대로 쓴다. 공연당 아티스트 1건 - 여러 DAY에 나와도 셋리스트·투표는 아티스트당 하나다(PM 확정).
 * 출연 DAY는 days(performance_days)에 둔다. DAY는 날짜가 아니라 1부터 세는 번호 - 동행 WatchDay(ordinal + 1)와 그대로 비교하려고.
 * 공연 기간이 줄어 범위를 벗어난 DAY는 PerformanceSync가 지운다.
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

    /** 출연 DAY. 비어 있을 수 없다(마지막 DAY가 빠지면 출연 정보를 지운다). 헤드라이너는 출연한 모든 DAY에서 헤드라이너다. */
    @ElementCollection
    @CollectionTable(name = "performance_days", joinColumns = @JoinColumn(name = "performance_id"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    @Column(name = "day_no", nullable = false)
    @SortNatural
    private SortedSet<Integer> days = new TreeSet<>();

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
    private Performance(Concert concert, Artist artist, int day, int displayOrder) {
        if (!concert.isFestival()) {
            throw new IllegalArgumentException("라인업은 페스티벌에만 등록할 수 있다");
        }
        this.concert = concert;
        this.artist = artist;
        this.days.add(validDay(concert, day));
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
        p.days.add(1);
        p.headliner = true;
        p.displayOrder = 1;
        p.expectedSongCount = p.defaultSongCount();
        return p;
    }

    /** 셋리스트·투표 대상: 단독 공연은 항상, 페스티벌은 헤드라이너이거나 셋리 투표를 켠 아티스트. */
    public boolean isSetlistTarget() {
        return !concert.isFestival() || headliner || setlistVoteEnabled;
    }

    public boolean hasDay(int day) {
        return days.contains(day);
    }

    /** 출연 DAY 추가(라인업에 같은 아티스트를 다른 DAY로 추가할 때). 이미 있는 DAY인지는 호출한 쪽이 먼저 본다(409). */
    public void addDay(int day) {
        days.add(validDay(concert, day));
    }

    /** 출연 DAY 목록을 통째로 바꾼다. 빈 목록은 400 - 출연을 없애려면 출연 정보를 지운다. */
    public void replaceDays(Collection<Integer> newDays) {
        if (newDays == null || newDays.isEmpty()) {
            throw new IllegalArgumentException("출연 DAY는 1개 이상이어야 한다");
        }
        SortedSet<Integer> valid = new TreeSet<>();
        for (Integer day : newDays) {
            if (day == null) throw new IllegalArgumentException("DAY는 비울 수 없다");
            valid.add(validDay(concert, day));
        }
        days.clear();
        days.addAll(valid);
    }

    /** 공연 기간이 줄었을 때: dayCount를 넘는 DAY를 뺀다. 남은 DAY가 없으면 true - 호출한 쪽이 출연 정보를 지운다. */
    public boolean dropDaysAfter(int dayCount) {
        days.removeIf(day -> day > dayCount);
        return days.isEmpty();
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

    /** 공연 일수. 기간 미정이면 0 - 이때는 어떤 DAY도 등록할 수 없다. */
    public static int dayCount(Concert concert) {
        if (concert.getStartDate() == null || concert.getEndDate() == null) return 0;
        return (int) ChronoUnit.DAYS.between(concert.getStartDate(), concert.getEndDate()) + 1;
    }

    private static int validDay(Concert concert, int day) {
        int days = dayCount(concert);
        if (days == 0) {
            throw new IllegalArgumentException("공연 기간 없이 라인업 DAY를 정할 수 없다");
        }
        if (day < 1 || day > days) {
            throw new IllegalArgumentException("DAY는 1~" + days + " 사이: " + day);
        }
        return day;
    }
}
