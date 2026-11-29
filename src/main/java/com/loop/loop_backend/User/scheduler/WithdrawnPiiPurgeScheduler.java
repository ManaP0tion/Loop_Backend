package com.loop.loop_backend.User.scheduler;

import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 탈퇴 회원의 개인정보 보관기간(pii_purge_at)이 지나면 카카오 회원번호·이메일을 삭제 (개인정보 처리방침, UserServiceImpl.piiPurgeAt). */
@Slf4j
@Component
@RequiredArgsConstructor
public class WithdrawnPiiPurgeScheduler {

    private final UserRepository userRepository;

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Seoul") // 매일 03:30
    @Transactional
    public void purge() {
        int purged = userRepository.purgeWithdrawnPii(Status.WITHDRAWN, LocalDateTime.now());
        if (purged > 0) log.info("개인정보 보관기간이 지난 탈퇴 회원 정보 삭제: {}건", purged);
    }
}
