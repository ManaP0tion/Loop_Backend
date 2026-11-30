package com.loop.loop_backend.auth.service;

import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.User.service.NicknameGenerator;
import com.loop.loop_backend.auth.dto.KakaoTokenResponseDto;
import com.loop.loop_backend.auth.dto.KakaoUserInfoDto;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.common.jwt.JwtTokenProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// 정지 중에 탈퇴한 회원의 재로그인이 USER_SUSPENDED로 막힐 때, login의 트랜잭션이 롤백돼 DB에는 탈퇴 상태가 그대로 남는지 검증한다.
// KakaoAuthServiceTest(Mockito)는 트랜잭션이 없어 롤백을 볼 수 없으므로, 실제 DB(H2)와 실제 트랜잭션으로 확인한다.
// 테스트 트랜잭션을 끄고(NOT_SUPPORTED) login을 TransactionTemplate 안에서 실행한다 - @Transactional과 같은 규칙(RuntimeException이면 롤백)이다.
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class KakaoAuthRejoinTransactionTest {

    private static final String REDIRECT_URI = "https://loop.io.kr/oauth/callback";
    private static final String KAKAO_PROVIDER_ID = "77";

    @Autowired private UserRepository userRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private KakaoAuthService kakaoAuthService;
    private TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        RestTemplate restTemplate = mock(RestTemplate.class);
        JwtTokenProvider jwtTokenProvider = mock(JwtTokenProvider.class);
        kakaoAuthService = new KakaoAuthService(userRepository, jwtTokenProvider, mock(RefreshTokenService.class),
                mock(AdminTwoFactorService.class), mock(NicknameGenerator.class));
        ReflectionTestUtils.setField(kakaoAuthService, "allowedRedirectUris", new String[]{REDIRECT_URI});
        ReflectionTestUtils.setField(kakaoAuthService, "authUrl", "https://kauth.kakao.com");
        ReflectionTestUtils.setField(kakaoAuthService, "apiUrl", "https://kapi.kakao.com");
        ReflectionTestUtils.setField(kakaoAuthService, "restTemplate", restTemplate);

        KakaoTokenResponseDto tokenResponse = new KakaoTokenResponseDto();
        ReflectionTestUtils.setField(tokenResponse, "accessToken", "kakao-access-token");
        KakaoUserInfoDto userInfo = new KakaoUserInfoDto();
        ReflectionTestUtils.setField(userInfo, "id", Long.valueOf(KAKAO_PROVIDER_ID));
        when(restTemplate.postForEntity(eq("https://kauth.kakao.com/oauth/token"), any(HttpEntity.class), eq(KakaoTokenResponseDto.class)))
                .thenReturn(ResponseEntity.ok(tokenResponse));
        when(restTemplate.exchange(eq("https://kapi.kakao.com/v2/user/me"), eq(HttpMethod.GET), any(HttpEntity.class), eq(KakaoUserInfoDto.class)))
                .thenReturn(ResponseEntity.ok(userInfo));
        when(jwtTokenProvider.createAccessToken(any())).thenReturn("access-token");
        when(jwtTokenProvider.createRefreshToken(any())).thenReturn("refresh-token");
    }

    // 테스트 트랜잭션이 없어 저장한 행이 남으므로 직접 지운다
    @AfterEach
    void tearDown() {
        userRepository.deleteAll();
    }

    private User withdrawnDuringSuspension(LocalDateTime suspendedUntil) {
        return tx.execute(status -> {
            User user = User.builder()
                    .authProvider(AuthProvider.KAKAO).providerId(KAKAO_PROVIDER_ID).status(Status.ACTIVE)
                    .onboardingCompleted(true)
                    .build();
            user.verifyEmail("user@example.com");
            user.suspend(suspendedUntil);
            user.withdraw(LocalDateTime.now().plusYears(1));
            return userRepository.save(user);
        });
    }

    private void login() {
        tx.executeWithoutResult(status -> kakaoAuthService.login("auth-code", REDIRECT_URI));
    }

    @Test
    @DisplayName("정지 중에 탈퇴한 회원의 재로그인이 막히면 롤백돼 DB에는 탈퇴 상태와 개인정보 보관기간이 그대로 남는다")
    void login_WhenRejoinBlockedBySuspension_RollsBackToWithdrawn() {
        User saved = withdrawnDuringSuspension(LocalDateTime.now().plusDays(7));

        assertThatThrownBy(this::login)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_SUSPENDED);

        User reloaded = userRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Status.WITHDRAWN);
        assertThat(reloaded.isSuspendedOnWithdraw()).isTrue();
        assertThat(reloaded.getPiiPurgeAt()).isNotNull();
        assertThat(reloaded.getProviderId()).isEqualTo(KAKAO_PROVIDER_ID);
        assertThat(reloaded.getEmail()).isEqualTo("user@example.com");
    }

    @Test
    @DisplayName("재로그인이 한 번 막힌 뒤 정지 기간이 끝나고 다시 로그인하면 ACTIVE로 재가입된다")
    void login_AfterBlockedAndSuspensionEnds_Reactivates() {
        User saved = withdrawnDuringSuspension(LocalDateTime.now().plusDays(7));
        assertThatThrownBy(this::login).isInstanceOf(BusinessException.class);

        // 정지 기간이 끝난 상황을 만든다 (롤백으로 suspendedUntil이 남아 있어야 이 값을 바꿀 수 있다)
        tx.executeWithoutResult(status -> {
            User user = userRepository.findById(saved.getId()).orElseThrow();
            ReflectionTestUtils.setField(user, "suspendedUntil", LocalDateTime.now().minusMinutes(1));
        });

        login();

        User reloaded = userRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Status.ACTIVE);
        assertThat(reloaded.getSuspendedUntil()).isNull();
        assertThat(reloaded.isSuspendedOnWithdraw()).isFalse();
        assertThat(reloaded.getPiiPurgeAt()).isNull();
    }
}
