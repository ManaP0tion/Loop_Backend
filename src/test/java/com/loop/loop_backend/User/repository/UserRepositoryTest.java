package com.loop.loop_backend.User.repository;

import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.scheduler.WithdrawnPiiPurgeScheduler;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

// 탈퇴 회원의 개인정보 보관기간(pii_purge_at) 관련 쿼리를 실제 DB(H2)로 검증한다.
@DataJpaTest
class UserRepositoryTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 3, 30);

    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager em;

    private User user(String providerId, String email) {
        User user = User.builder()
                .authProvider(AuthProvider.KAKAO).providerId(providerId).status(Status.ACTIVE)
                .build();
        if (email != null) user.verifyEmail(email);
        return userRepository.save(user);
    }

    private User withdrawn(String providerId, String email, LocalDateTime piiPurgeAt) {
        User user = user(providerId, email);
        user.withdraw(piiPurgeAt);
        return user;
    }

    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    private User reload(User user) {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    // ── purgeWithdrawnPii ────────────────────────────────────────────

    @Test
    @DisplayName("개인정보 보관기간이 지난 탈퇴 회원만 카카오 회원번호·이메일이 지워진다")
    void purgeWithdrawnPii_DeletesOnlyExpiredRows() {
        User expired = withdrawn("kakao-expired", "expired@loop.com", NOW.minusDays(1));
        User dueNow = withdrawn("kakao-due", "due@loop.com", NOW);
        User notYet = withdrawn("kakao-later", "later@loop.com", NOW.plusDays(1));
        User active = user("kakao-active", "active@loop.com");
        flushAndClear();

        int purged = userRepository.purgeWithdrawnPii(Status.WITHDRAWN, NOW);

        assertThat(purged).isEqualTo(2);
        User expiredAfter = reload(expired);
        assertThat(expiredAfter.getProviderId()).isNull();
        assertThat(expiredAfter.getEmail()).isNull();
        assertThat(expiredAfter.getPiiPurgeAt()).isNull();
        assertThat(reload(dueNow).getProviderId()).isNull();

        User notYetAfter = reload(notYet);
        assertThat(notYetAfter.getProviderId()).isEqualTo("kakao-later");
        assertThat(notYetAfter.getEmail()).isEqualTo("later@loop.com");
        assertThat(reload(active).getEmail()).isEqualTo("active@loop.com");
    }

    @Test
    @DisplayName("삭제된 탈퇴 회원은 정지 중 탈퇴 표시도 지워져 같은 카카오 계정으로 다시 찾을 수 없다")
    void purgeWithdrawnPii_ClearsSuspendedFlagAndProviderLookup() {
        User user = user("kakao-suspended", "s@loop.com");
        user.suspend(null);
        user.withdraw(NOW.minusMinutes(1));
        flushAndClear();

        userRepository.purgeWithdrawnPii(Status.WITHDRAWN, NOW);

        assertThat(reload(user).isSuspendedOnWithdraw()).isFalse();
        assertThat(userRepository.findByAuthProviderAndProviderId(AuthProvider.KAKAO, "kakao-suspended")).isEmpty();
    }

    @Test
    @DisplayName("스케줄러는 현재 시각 기준으로 개인정보 보관기간이 지난 탈퇴 회원 정보만 지운다")
    void scheduler_Purge_DeletesOnlyExpiredAsOfNow() {
        User expired = withdrawn("kakao-expired", "expired@loop.com", LocalDateTime.now().minusMinutes(1));
        User notYet = withdrawn("kakao-later", "later@loop.com", LocalDateTime.now().plusDays(1));
        flushAndClear();

        new WithdrawnPiiPurgeScheduler(userRepository).purge();

        assertThat(reload(expired).getProviderId()).isNull();
        assertThat(reload(expired).getEmail()).isNull();
        assertThat(reload(notYet).getProviderId()).isEqualTo("kakao-later");
    }

    // ── 이메일 중복 검사 ─────────────────────────────────────────────

    @Test
    @DisplayName("개인정보 보관기간에 남겨 둔 탈퇴 회원의 이메일은 중복으로 보지 않는다")
    void existsByEmailAndStatusNot_IgnoresWithdrawnUser() {
        withdrawn("kakao-w", "kept@loop.com", NOW.plusDays(30));
        user("kakao-a", "active@loop.com");
        flushAndClear();

        assertThat(userRepository.existsByEmailAndStatusNot("kept@loop.com", Status.WITHDRAWN)).isFalse();
        assertThat(userRepository.existsByEmailAndStatusNot("active@loop.com", Status.WITHDRAWN)).isTrue();
    }

    @Test
    @DisplayName("이메일 중복 검사에서 자기 자신과 탈퇴 회원은 빼고 다른 활동 회원만 중복으로 본다")
    void existsByEmailAndIdNotAndStatusNot_ExcludesSelfAndWithdrawn() {
        User me = user("kakao-me", "me@loop.com");
        user("kakao-other", "other@loop.com");
        withdrawn("kakao-w", "kept@loop.com", NOW.plusDays(30));
        flushAndClear();

        assertThat(userRepository.existsByEmailAndIdNotAndStatusNot("me@loop.com", me.getId(), Status.WITHDRAWN)).isFalse();
        assertThat(userRepository.existsByEmailAndIdNotAndStatusNot("other@loop.com", me.getId(), Status.WITHDRAWN)).isTrue();
        assertThat(userRepository.existsByEmailAndIdNotAndStatusNot("kept@loop.com", me.getId(), Status.WITHDRAWN)).isFalse();
    }
}
