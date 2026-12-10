package com.loop.loop_backend.User.init;

import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.User.service.UserServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 1회성 마이그레이션: 약관 동의 완료인데 termsVersion이 비어 있는 기존 회원에 "v2"를 채운다.
 * 대상이 없으면 아무 일도 하지 않는다 — 모든 행이 채워진 뒤에는 이 클래스를 삭제해도 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TermsVersionBackfill implements ApplicationRunner {

    private final UserRepository userRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int updated = userRepository.backfillTermsVersion(UserServiceImpl.CURRENT_TERMS_VERSION);
        if (updated > 0) log.info("약관 버전 backfill 완료: {}건 → {}", updated, UserServiceImpl.CURRENT_TERMS_VERSION);
    }
}
