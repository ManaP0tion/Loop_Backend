package com.loop.loop_backend.Config;

import com.loop.loop_backend.ConcertImport.migration.KopisShowtimeBackfill;
import com.loop.loop_backend.ConcertImport.migration.KopisShowtimeBackfillRunner;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.Map;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

// 데이터 이관(공연 일정 구조 변경)용 스위치 요구사항:
// - 스케줄러는 평소처럼 켜져 있고, loop.scheduling.enabled=false일 때만 꺼진다(이관 중 일회성 실행에서 메일·정리 작업이 돌지 않게).
// - KOPIS 공연 시각 보정 러너는 평소에는 만들어지지 않고, loop.migration.kopis-showtimes.enabled=true일 때만 만들어진다.
// - 이관 실행서(ops/concert-schedules-migration/README.md)는 docker compose -e 환경 변수로 켜고 끈다 - 그 이름 그대로 동작해야 한다.
class MigrationSwitchesTest {

    private final ApplicationContextRunner scheduling = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfig.class);

    private final ApplicationContextRunner backfill = new ApplicationContextRunner()
            .withBean(KopisShowtimeBackfill.class, () -> mock(KopisShowtimeBackfill.class))
            .withUserConfiguration(KopisShowtimeBackfillRunner.class);

    /** 실제 기동처럼 OS 환경 변수 소스를 넣고 Spring Boot의 느슨한 이름 연결(ConfigurationPropertySources)을 붙인다. */
    private static ApplicationContextInitializer<ConfigurableApplicationContext> envVars(Map<String, Object> vars) {
        return ctx -> {
            ctx.getEnvironment().getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                    StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, vars));
            ConfigurationPropertySources.attach(ctx.getEnvironment());
        };
    }

    @Test
    void 실행서의_환경_변수_이름으로_스케줄러를_끄고_KOPIS_보정_러너를_켤_수_있다() {
        scheduling.withInitializer(envVars(Map.of("LOOP_SCHEDULING_ENABLED", "false")))
                .run(ctx -> assertThat(ctx).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class));
        backfill.withInitializer(envVars(Map.of("LOOP_MIGRATION_KOPIS_SHOWTIMES_ENABLED", "true")))
                .run(ctx -> assertThat(ctx).hasSingleBean(KopisShowtimeBackfillRunner.class));
        // 켜진 러너를 만들기만 하고 실행하지는 않는다(ApplicationContextRunner는 ApplicationRunner를 부르지 않는다)
    }

    @Test
    void 스케줄러는_설정이_없으면_켜지고_false면_꺼진다() {
        scheduling.run(ctx -> assertThat(ctx).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
        scheduling.withPropertyValues("loop.scheduling.enabled=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
        scheduling.withPropertyValues("loop.scheduling.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test
    void KOPIS_시각_보정_러너는_켰을_때만_만들어진다() {
        backfill.run(ctx -> assertThat(ctx).doesNotHaveBean(KopisShowtimeBackfillRunner.class));
        backfill.withPropertyValues("loop.migration.kopis-showtimes.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(KopisShowtimeBackfillRunner.class));
        // 켠 경우는 실행하면 System.exit로 끝나므로 여기서는 띄우지 않는다(ConcertScheduleMigrationMySqlTest가 보정 로직을 검증)
    }
}
