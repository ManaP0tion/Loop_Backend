package com.loop.loop_backend.User.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class UserTest {

    private User newUser() {
        return User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId("kakao-1")
                .status(Status.ACTIVE)
                .onboardingCompleted(true)
                .build();
    }

    @Test
    void 이메일_인증을_하지_않은_사용자는_emailVerified가_false다() {
        User user = newUser();

        assertThat(user.isEmailVerified()).isFalse();
    }

    @Test
    void verifyEmail_호출_후에는_emailVerified가_true다() {
        User user = newUser();

        user.verifyEmail("user@example.com");

        assertThat(user.isEmailVerified()).isTrue();
    }

    @Test
    void 전체_예매_알림_메일은_기본으로_켜져_있다() {
        User user = newUser();

        assertThat(user.isConcertReminderEmail()).isTrue();
    }

    @Test
    void 탈퇴하면_전체_예매_알림이_꺼지고_재가입하면_기본값인_켜짐으로_돌아온다() {
        User user = newUser();

        user.withdraw();
        assertThat(user.isConcertReminderEmail()).isFalse();

        user.reactivate();
        assertThat(user.isConcertReminderEmail()).isTrue();
    }

    @Test
    void 필수_약관에_모두_동의하면_agreementsCompleted가_true다() {
        User user = newUser();

        user.agreeToTerms(true, true, true, false, "v2");

        assertThat(user.isAge14Agreed()).isTrue();
        assertThat(user.isTermsAgreed()).isTrue();
        assertThat(user.isPrivacyAgreed()).isTrue();
        assertThat(user.isProfileInfoAgreed()).isFalse();
        assertThat(user.isAgreementsCompleted()).isTrue();
        assertThat(user.getAgreedAt()).isNotNull();
    }

    @Test
    void 필수_약관_중_하나라도_false면_agreementsCompleted는_false다() {
        User user = newUser();

        user.agreeToTerms(true, false, true, true, "v2");

        assertThat(user.isAgreementsCompleted()).isFalse();
    }

    @Test
    void 재가입시_약관_동의_상태도_모두_초기화된다() {
        User user = newUser();
        user.agreeToTerms(true, true, true, true, "v2");
        user.withdraw();

        user.reactivate();

        assertThat(user.isAge14Agreed()).isFalse();
        assertThat(user.isTermsAgreed()).isFalse();
        assertThat(user.isPrivacyAgreed()).isFalse();
        assertThat(user.isProfileInfoAgreed()).isFalse();
        assertThat(user.isAgreementsCompleted()).isFalse();
        assertThat(user.getAgreedAt()).isNull();
    }

    @Test
    @DisplayName("정지 중에 탈퇴하고 정지가 안 끝난 채 재가입하면 다시 정지 상태가 된다")
    void reactivate_WhenSuspensionNotOver_StaysSuspended() {
        User user = newUser();
        user.suspend(LocalDateTime.now().plusDays(7));
        user.withdraw(LocalDateTime.now().plusDays(7));

        user.reactivate(false);

        assertThat(user.getStatus()).isEqualTo(Status.SUSPENDED);
        assertThat(user.getSuspendedUntil()).isNotNull();
        assertThat(user.getPiiPurgeAt()).isNull();
    }

    @Test
    @DisplayName("개인정보 보관기간 중에 다른 계정이 같은 이메일을 인증했으면 재가입 시 이메일을 비운다")
    void reactivate_WhenEmailTakenByOther_ClearsEmail() {
        User user = newUser();
        user.verifyEmail("user@example.com");
        user.withdraw(LocalDateTime.now().plusDays(30));

        user.reactivate(true);

        assertThat(user.getStatus()).isEqualTo(Status.ACTIVE);
        assertThat(user.getEmail()).isNull();
    }
}