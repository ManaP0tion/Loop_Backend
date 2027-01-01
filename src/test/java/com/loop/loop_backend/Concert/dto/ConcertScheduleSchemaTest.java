package com.loop.loop_backend.Concert.dto;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverterContextImpl;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// 공연 일정 응답의 스웨거 계약(STEP 6). ConcertDetailDtoSchemaTest와 같은 방식으로 실제 OpenAPI 스키마를 만들어 본다.
// - 공연 일정(showtimes)의 scheduleId·day·date는 항상 있다(required).
// - 공연 조회(GET /api/concerts/{id}) 응답은 기존 요약 필드를 감싸지 않고 같은 깊이에 두고 showtimes를 더한다.
class ConcertScheduleSchemaTest {

    private Schema<?> resolve(Class<?> dtoClass) {
        ModelResolver resolver = new ModelResolver(Json31.mapper()).openapi31(true);
        return new ModelConverterContextImpl(resolver).resolve(new AnnotatedType(dtoClass));
    }

    @Test
    void 공연_일정의_scheduleId_day_date는_required다() {
        Schema<?> schema = resolve(ConcertShowtimeDto.class);

        assertThat(schema.getRequired()).contains("scheduleId", "day", "date");
        assertThat(schema.getProperties()).containsKeys("scheduleId", "day", "date", "startTime");
    }

    @Test
    void 공연_조회_응답은_요약_필드를_펼쳐서_두고_공연_일정을_더한다() {
        Schema<?> schema = resolve(ConcertSummaryWithShowtimesDto.class);

        assertThat(schema.getProperties()).containsKeys("concertId", "title", "startDate", "endDate", "showtimes");
        assertThat(schema.getProperties()).doesNotContainKey("concert");
        assertThat(schema.getRequired()).contains("showtimes");
    }

    @Test
    void 예정_공연_상세의_공연_일정에도_scheduleId가_있다() {
        Schema<?> showtimes = (Schema<?>) resolve(ConcertUpcomingDetailDto.class).getProperties().get("showtimes");

        assertThat(showtimes.getItems().get$ref()).endsWith("ConcertShowtimeDto"); // 위의 scheduleId required 스키마와 같은 것
    }
}
