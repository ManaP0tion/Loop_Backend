package com.loop.loop_backend.User.service;

import com.loop.loop_backend.Mail.service.MailService;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// 이메일 인증(verifyCode)의 중복 검사를 실제 DB(H2)로 검증한다. EmailVerificationServiceImplTest는 중복 검사 결과를 mock으로 정하므로
// 탈퇴 회원이 개인정보 보관기간에 남겨 둔 이메일이 실제 쿼리에서 빠지는지는 여기서 확인한다. Redis(인증 코드 저장소)만 mock이다.
@DataJpaTest
class EmailVerificationWithdrawnEmailTest {

    private static final String EMAIL = "fan@loop.com";
    private static final String CODE = "123456";

    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager em;

    private ValueOperations<String, String> valueOperations;
    private EmailVerificationServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        service = new EmailVerificationServiceImpl(redisTemplate, mock(MailService.class), userRepository);
    }

    private User user(String providerId) {
        return userRepository.save(User.builder()
                .authProvider(AuthProvider.KAKAO).providerId(providerId).status(Status.ACTIVE)
                .build());
    }

    // sendCode로 EMAIL에 CODE를 보낸 상태를 만든다
    private void codeSentTo(User user) {
        when(valueOperations.get("email_verify_email:" + user.getId())).thenReturn(EMAIL);
        when(valueOperations.get("email_verify_code:" + user.getId())).thenReturn(CODE);
    }

    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    @Test
    @DisplayName("탈퇴 회원이 개인정보 보관기간에 남겨 둔 이메일은 다른 회원이 인증할 수 있다")
    void verifyCode_WithEmailRetainedByWithdrawnUser_Succeeds() {
        User withdrawn = user("kakao-withdrawn");
        withdrawn.verifyEmail(EMAIL);
        withdrawn.withdraw(LocalDateTime.now().plusDays(30));
        User me = user("kakao-me");
        flushAndClear();
        codeSentTo(me);

        service.verifyCode(me.getId(), EMAIL, CODE);
        flushAndClear();

        assertThat(userRepository.findById(me.getId()).orElseThrow().getEmail()).isEqualTo(EMAIL);
        // 탈퇴 회원 행의 이메일은 개인정보 보관기간이 끝날 때까지 그대로 남는다
        assertThat(userRepository.findById(withdrawn.getId()).orElseThrow().getEmail()).isEqualTo(EMAIL);
        // 탈퇴 회원이 이제 재가입하면 이메일이 다른 회원에게 넘어간 것으로 판단된다 (KakaoAuthService에서 이메일을 비운다)
        assertThat(userRepository.existsByEmailAndIdNotAndStatusNot(EMAIL, withdrawn.getId(), Status.WITHDRAWN)).isTrue();
    }

    @Test
    @DisplayName("활동 중인 다른 회원이 쓰는 이메일을 인증하면 DUPLICATE_EMAIL이고 이메일이 저장되지 않는다")
    void verifyCode_WithEmailUsedByActiveUser_ThrowsDuplicateEmail() {
        User owner = user("kakao-owner");
        owner.verifyEmail(EMAIL);
        User me = user("kakao-me");
        flushAndClear();
        codeSentTo(me);

        assertThatThrownBy(() -> service.verifyCode(me.getId(), EMAIL, CODE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.DUPLICATE_EMAIL);

        flushAndClear();
        assertThat(userRepository.findById(me.getId()).orElseThrow().getEmail()).isNull();
    }

    @Test
    @DisplayName("정지 중인 회원이 쓰는 이메일도 중복으로 본다 (탈퇴 회원만 중복 검사에서 빠진다)")
    void verifyCode_WithEmailUsedBySuspendedUser_ThrowsDuplicateEmail() {
        User suspended = user("kakao-suspended");
        suspended.verifyEmail(EMAIL);
        suspended.suspend(null);
        User me = user("kakao-me");
        flushAndClear();
        codeSentTo(me);

        assertThatThrownBy(() -> service.verifyCode(me.getId(), EMAIL, CODE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.DUPLICATE_EMAIL);
    }
}
