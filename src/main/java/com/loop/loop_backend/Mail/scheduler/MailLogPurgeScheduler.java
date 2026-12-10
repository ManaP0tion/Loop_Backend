package com.loop.loop_backend.Mail.scheduler;

import com.loop.loop_backend.Mail.repository.MailLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 발송일로부터 1년이 지난 메일 로그를 매일 삭제한다 (개인정보 처리방침). */
@Slf4j
@Component
@RequiredArgsConstructor
public class MailLogPurgeScheduler {

    private final MailLogRepository mailLogRepository;

    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul") // 매일 04:00
    @Transactional
    public void purge() {
        int deleted = mailLogRepository.deleteBySentAtBefore(LocalDateTime.now().minusYears(1));
        if (deleted > 0) log.info("1년 경과 메일 로그 삭제: {}건", deleted);
    }
}
