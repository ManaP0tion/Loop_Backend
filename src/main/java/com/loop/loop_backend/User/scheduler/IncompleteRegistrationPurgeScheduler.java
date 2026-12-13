package com.loop.loop_backend.User.scheduler;

import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.auth.service.RefreshTokenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 카카오 로그인 후 7일 안에 약관 동의 + 이메일 인증을 마치지 않은 계정을 삭제한다 (개인정보 처리방침).
 * 가입 미완료 계정은 활동 데이터가 없으므로 User 레코드와 리프레시 토큰만 정리하면 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IncompleteRegistrationPurgeScheduler {

    private final UserRepository userRepository;
    private final RefreshTokenService refreshTokenService;

    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul") // 매일 04:00
    @Transactional
    public void purge() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(7);
        List<User> targets = userRepository.findIncompleteRegistrations(Status.ACTIVE, cutoff);
        if (targets.isEmpty()) return;

        for (User user : targets) {
            refreshTokenService.delete(user.getId());
        }
        userRepository.deleteAll(targets);
        log.info("가입 미완료 계정 삭제: {}건", targets.size());
    }
}
