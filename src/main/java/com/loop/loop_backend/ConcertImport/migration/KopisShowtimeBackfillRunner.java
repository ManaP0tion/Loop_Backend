package com.loop.loop_backend.ConcertImport.migration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * KopisShowtimeBackfill을 한 번 실행하고 앱을 끝낸다. 평소에는 만들어지지 않는다(기본값 꺼짐).
 * 실행: 환경변수 LOOP_MIGRATION_KOPIS_SHOWTIMES_ENABLED=true, LOOP_SCHEDULING_ENABLED=false로 일회성 컨테이너를 띄운다
 * (ops/concert-schedules-migration/README.md 6단계). 실패하면 종료 코드 1로 끝난다 - 다시 실행하면 남은 공연만 처리한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "loop.migration.kopis-showtimes", name = "enabled", havingValue = "true")
public class KopisShowtimeBackfillRunner implements ApplicationRunner {

    private final KopisShowtimeBackfill backfill;
    private final ConfigurableApplicationContext context;

    @Override
    public void run(ApplicationArguments args) {
        int code = 0;
        try {
            KopisShowtimeBackfill.Result result = backfill.run();
            log.info("KOPIS 공연 시각 보정 완료: {}", result);
        } catch (RuntimeException e) {
            log.error("KOPIS 공연 시각 보정 실패 - 다시 실행하면 남은 공연만 처리한다", e);
            code = 1;
        }
        int exitCode = code;
        System.exit(SpringApplication.exit(context, () -> exitCode));
    }
}
