package com.loop.loop_backend.CompanionPost.domain;

import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import com.loop.loop_backend.User.domain.User;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "companion_posts",
        uniqueConstraints = @UniqueConstraint(
                name = CompanionPost.UQ_USER_SCHEDULE,
                columnNames = {"user_id", "schedule_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CompanionPost {

    /** 한 사람은 관람일(공연 일정)마다 프로필 하나. 동시 작성으로 이 제약에 걸리면 '이미 있음' 409로 바꾼다. */
    public static final String UQ_USER_SCHEDULE = "uq_companion_user_schedule";
    /** companion_posts → concert_schedules FK. 작성 중 일정이 지워졌거나, 일정 삭제가 이 제약에 걸린 경우를 구분하는 데 쓴다. */
    public static final String FK_SCHEDULE = "fk_companion_post_schedule";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "concert_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Concert concert;

    /**
     * 관람일 = 이 공연의 일정 하나. 예전 DAY 번호(watch_day) 대신 일정을 가리켜서, 가운데 날짜가 추가돼 DAY가 밀려도 관람 날짜는 그대로다.
     * 일정은 이 글이 있는 동안 지울 수 없다(서비스 409 + DB FK RESTRICT). 작성 후 관람일은 바꾸지 않는다(채팅·하트·중복 규칙이 관람일에 묶여 있다).
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "schedule_id", nullable = false, updatable = false,
            foreignKey = @ForeignKey(name = FK_SCHEDULE))
    private ConcertSchedule schedule;

    //함께 하고 싶은 것, 다중선택 별도 테이블
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "companion_post_activities",
            joinColumns = @JoinColumn(name = "companion_post_id")
    )
    @OnDelete(action = OnDeleteAction.CASCADE)
    @Enumerated(EnumType.STRING)
    @Column(name = "activity")
    @NotNull
    @BatchSize(size = 20)
    private Set<CompanionActivity> activities = new HashSet<>();

    // 함께하고 싶은 것에 공연 관람(CONCERT)을 선택했을 때만 의미 있는 값 - 그 외엔 null 허용
    @Enumerated(EnumType.STRING)
    @Column(name = "watch_style")
    private WatchStyle watchStyle;

    @Column(name = "message_to_companion", length = 200)
    @Size(max = 200)
    private String messageToCompanion;

    @Column(name = "visible", nullable = false)
    private boolean visible;

    @Column(name = "same_gender_only", nullable = false)
    private boolean sameGenderOnly;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    private CompanionPost(User user, Concert concert, ConcertSchedule schedule,
                          Set<CompanionActivity> activities,
                          WatchStyle watchStyle, String messageToCompanion, boolean sameGenderOnly){
        // 서비스가 공연에서 찾은 일정을 넘긴다. 다른 공연의 일정이 섞이지 않게 한 번 더 막는다
        if (schedule == null || concert.findSchedule(schedule.getId()).isEmpty()) {
            throw new IllegalArgumentException("이 공연의 일정이 아니다");
        }
        this.user = user;
        this.concert = concert;
        this.schedule = schedule;
        this.activities = activities;
        this.watchStyle = watchStyle;
        this.messageToCompanion = messageToCompanion;
        this.visible = true;
        this.sameGenderOnly = sameGenderOnly;
    }


    public void toggleVisible(boolean visible){
        this.visible = visible;
    }

    public void update(Set<CompanionActivity> activities, WatchStyle watchStyle, String messageToCompanion,
                        boolean sameGenderOnly) {
        this.activities = activities;
        this.watchStyle = watchStyle;
        this.messageToCompanion = messageToCompanion;
        this.sameGenderOnly = sameGenderOnly;
    }

    /** 관람 날짜 = 고른 일정의 날짜. */
    public LocalDate getWatchDate() {
        return schedule.getDate();
    }

    /**
     * 관람 DAY 표시값("DAY1"). 저장하지 않고 공연 일정 목록에서 날짜순으로 계산한다(DAY5 이상도 같은 형식).
     * 응답 형식을 예전 WatchDay enum 이름과 같게 둔다.
     */
    public String getWatchDay() {
        return "DAY" + concert.dayOf(schedule);
    }

    // 관람일 다음날 오전 10시까지는 노출, 그 이후 만료 처리
    public boolean isExpired(LocalDateTime now) {
        return !now.isBefore(getWatchDate().plusDays(1).atTime(10, 0));
    }
}
