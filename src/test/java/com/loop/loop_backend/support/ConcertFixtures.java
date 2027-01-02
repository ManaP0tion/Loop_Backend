package com.loop.loop_backend.support;

import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertSchedule;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 테스트용 공연 일정 만들기. 공연 날짜는 일정 목록이 원본이라(시작일·종료일은 일정에서 계산),
 * 테스트 데이터도 builder의 시작일·종료일 대신 실제 일정으로 만든다.
 *
 * - 저장할 공연: 저장하기 전에 일정을 넣으면 공연을 저장할 때 일정도 함께 저장되어 id가 생긴다(IDENTITY + cascade).
 * - mock 테스트: 저장하지 않으므로 withScheduleIds로 일정 id를 직접 붙인다(동행글·라인업은 공연 안에서 id로 일정을 찾는다).
 */
public final class ConcertFixtures {

    private ConcertFixtures() {
    }

    /** 시각 미정인 일정을 날짜마다 넣는다(날짜순으로 DAY1, DAY2...). 같은 공연을 돌려준다. */
    public static Concert scheduled(Concert concert, LocalDate... dates) {
        concert.replaceSchedules(Arrays.stream(dates).map(d -> new ConcertSchedule.Slot(d, null)).toList());
        return concert;
    }

    /** start부터 days일 동안 이어지는 일정(시각 미정). */
    public static Concert scheduledDays(Concert concert, LocalDate start, int days) {
        List<ConcertSchedule.Slot> slots = new ArrayList<>();
        for (int i = 0; i < days; i++) slots.add(new ConcertSchedule.Slot(start.plusDays(i), null));
        concert.replaceSchedules(slots);
        return concert;
    }

    /**
     * start ~ end의 매일이 일정인 공연(예전 '기간' 데이터와 같은 모양).
     * 시작일이 없으면 날짜 미정(일정 없음), 종료일이 없으면 시작일 하루 - 일정 구조에서는 종료일만 빠진 공연이 없다.
     */
    public static Concert period(Concert concert, LocalDate start, LocalDate end) {
        if (start == null) return concert;
        if (end == null) end = start;
        return scheduledDays(concert, start, (int) java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1);
    }

    /** DAY n(1부터, 날짜순)의 일정. */
    public static ConcertSchedule day(Concert concert, int day) {
        return concert.getSchedules().get(day - 1);
    }

    /**
     * mock 테스트용: 저장하지 않은 일정에 id를 붙인다. DAY n의 id = scheduleId(공연 id, n) - 테스트가 요청에 넣을 값을 바로 계산할 수 있게.
     * 공연 id가 먼저 있어야 한다.
     */
    public static Concert withScheduleIds(Concert concert) {
        List<ConcertSchedule> schedules = concert.getSchedules();
        for (int i = 0; i < schedules.size(); i++) {
            ReflectionTestUtils.setField(schedules.get(i), "id", scheduleId(concert.getId(), i + 1));
        }
        return concert;
    }

    /** withScheduleIds가 붙이는 DAY n의 일정 id. */
    public static long scheduleId(long concertId, int day) {
        return concertId * 100 + day;
    }
}
