package com.loop.loop_backend.Concert.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 공연 일정: 공연하는 날 하루가 한 건이다. 공연 날짜의 원본이고, 공연의 시작일·종료일은 이 목록에서 나온다.
 * 라인업(출연일)과 동행글(관람일)이 DAY 번호 대신 이 일정의 id를 가리키게 된다 - DAY 번호는 날짜순으로 매번 계산하는 표시값이다.
 *
 * 날짜는 만든 뒤 바꾸지 않는다(updatable = false, setter 없음). 같은 id가 다른 날짜를 가리키면 그 id를 참조하는
 * 라인업·동행글의 날짜가 몰래 바뀌는데, FK는 이것을 막지 못한다. 날짜를 바꾸려면 이 일정을 지우고 새 일정을 만든다.
 * 시각은 미정이면 null이고, 참조가 있어도 바꿀 수 있다.
 *
 * 생성과 시각 변경은 Concert만 한다(생성자·changeStartTime이 패키지 전용) - 시작일·종료일을 함께 맞춰야 해서.
 */
@Entity
@Table(name = "concert_schedules",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_concert_schedule_date",
                columnNames = {"concert_id", "show_date"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConcertSchedule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 공연이 DB 단에서 지워질 때(아티스트 삭제 연쇄)도 일정이 남지 않게 한다. JPA로 지울 때는 Concert의 cascade가 먼저 지운다.
    // 일정이 다른 공연으로 옮겨 가는 일은 없다(updatable = false) - 날짜와 같은 이유로 id가 가리키는 대상이 바뀌지 않게.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "concert_id", nullable = false, updatable = false,
            foreignKey = @ForeignKey(name = "fk_concert_schedule_concert"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Concert concert;

    @Column(name = "show_date", nullable = false, updatable = false)
    private LocalDate date;

    @Column(name = "start_time")
    private LocalTime startTime;

    ConcertSchedule(Concert concert, LocalDate date, LocalTime startTime) {
        if (date == null) throw new IllegalArgumentException("공연 날짜는 비울 수 없다");
        this.concert = concert;
        this.date = date;
        this.startTime = startTime;
    }

    void changeStartTime(LocalTime startTime) {
        this.startTime = startTime;
    }

    /**
     * 일정 목록을 바꿀 때 넘기는 목표 값(날짜 + 시각). 어드민 등록·수정과 KOPIS 승인이 모두 이 형태로 Concert에 넘긴다.
     * 엔티티가 아니라 값이라 id가 없다 - 어느 일정을 남기고 만들지는 Concert가 날짜로 정한다.
     */
    public record Slot(LocalDate date, LocalTime startTime) {
    }
}
