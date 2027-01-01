package com.loop.loop_backend.Config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 스케줄러(@Scheduled) 켜기. 기본은 켜짐이고, loop.scheduling.enabled=false(환경변수 LOOP_SCHEDULING_ENABLED=false)면 끈다.
 * 데이터 이관 같은 일회성 실행에서 메일 발송·정리 작업이 함께 돌아 데이터가 쓰이지 않게 하려는 것
 * (ops/concert-schedules-migration/README.md). 평소 배포에서는 설정하지 않는다.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "loop.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
