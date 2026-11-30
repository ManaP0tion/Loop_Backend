package com.loop.loop_backend.User.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loop.loop_backend.Setlist.repository.SetlistVoteRepository;
import com.loop.loop_backend.Block.repository.BlockRepository;
import com.loop.loop_backend.Chat.service.ChatService;
import com.loop.loop_backend.Report.repository.SanctionRecordRepository;
import com.loop.loop_backend.CompanionHeart.repository.CompanionHeartRepository;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.ConcertScrap.repository.ConcertScrapRepository;
import com.loop.loop_backend.FavoriteArtist.repository.FavoriteArtistRepository;
import com.loop.loop_backend.HashTag.repository.UserHashtagRepository;
import com.loop.loop_backend.Storage.service.S3StorageService;
import com.loop.loop_backend.TicketAlarm.repository.TicketAlarmRepository;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.ConsentSource;
import com.loop.loop_backend.User.domain.ConsentType;
import com.loop.loop_backend.User.domain.MarketingConsentHistory;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.dto.NotificationSettingsRequestDto;
import com.loop.loop_backend.User.dto.OnboardingRequestDto;
import com.loop.loop_backend.User.dto.TermsAgreementRequestDto;
import com.loop.loop_backend.User.repository.MarketingConsentHistoryRepository;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.auth.service.RefreshTokenService;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceImplTest {

    @Mock UserRepository userRepository;
    @Mock UserHashtagRepository userHashtagRepository;
    @Mock FavoriteArtistRepository favoriteArtistRepository;
    @Mock CompanionPostRepository companionPostRepository;
    @Mock CompanionHeartRepository companionHeartRepository;
    @Mock ConcertScrapRepository concertScrapRepository;
    @Mock SetlistVoteRepository setlistVoteRepository;
    @Mock TicketAlarmRepository ticketAlarmRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock S3StorageService s3StorageService;
    @Mock ChatService chatService;
    @Mock RefreshTokenService refreshTokenService;
    @Mock BlockRepository blockRepository;
    @Mock SanctionRecordRepository sanctionRecordRepository;
    @Mock MarketingConsentHistoryRepository marketingConsentHistoryRepository;
    @InjectMocks UserServiceImpl userService;

    private static final Long USER_ID = 1L;

    private User testUser() {
        return User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId("kakao-1")
                .status(Status.ACTIVE)
                .onboardingCompleted(true)
                .build();
    }

    // ── updateNotificationSettings ───────────────────────────────────────

    @Test
    void 셋리스트_결과_알림은_기본_ON이고_null이면_그대로_값이면_바뀐다() {
        User user = testUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        assertThat(user.isSetlistResultEmail()).isTrue();

        NotificationSettingsRequestDto keep = new NotificationSettingsRequestDto();
        keep.setChatNotificationEmail(true);
        userService.updateNotificationSettings(USER_ID, keep);
        assertThat(user.isSetlistResultEmail()).isTrue();

        NotificationSettingsRequestDto off = new NotificationSettingsRequestDto();
        off.setSetlistResultEmail(false);
        userService.updateNotificationSettings(USER_ID, off);
        assertThat(user.isSetlistResultEmail()).isFalse();
        assertThat(user.isChatNotificationEmail()).isTrue();
    }

    @Test
    void 채팅_알림은_기본_ON이고_끌_수_있다() {
        User user = testUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        assertThat(user.isChatNotificationEmail()).isTrue();

        NotificationSettingsRequestDto off = new NotificationSettingsRequestDto();
        off.setChatNotificationEmail(false);
        userService.updateNotificationSettings(USER_ID, off);
        assertThat(user.isChatNotificationEmail()).isFalse();
    }

    @Test
    void 새_공연_알림은_기본_OFF이고_켜고_끌_수_있으며_다른_알림_설정은_바뀌지_않는다() {
        User user = testUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        assertThat(user.isNewConcertEmail()).isFalse();
        boolean chatBefore = user.isChatNotificationEmail();

        NotificationSettingsRequestDto on = new NotificationSettingsRequestDto();
        on.setNewConcertEmail(true);
        assertThat(userService.updateNotificationSettings(USER_ID, on).isNewConcertEmail()).isTrue();
        assertThat(user.isSetlistResultEmail()).isTrue();
        assertThat(user.isChatNotificationEmail()).isEqualTo(chatBefore);

        NotificationSettingsRequestDto keep = new NotificationSettingsRequestDto();
        keep.setChatNotificationEmail(true);
        userService.updateNotificationSettings(USER_ID, keep);
        assertThat(user.isNewConcertEmail()).isTrue();

        NotificationSettingsRequestDto off = new NotificationSettingsRequestDto();
        off.setNewConcertEmail(false);
        userService.updateNotificationSettings(USER_ID, off);
        assertThat(user.isNewConcertEmail()).isFalse();
        assertThat(user.isChatNotificationEmail()).isTrue();
    }

    // ── 광고성 수신 동의 이력 (새 공연 알림) ─────────────────────────────────

    private static NotificationSettingsRequestDto newConcertEmail(Boolean value) {
        NotificationSettingsRequestDto dto = new NotificationSettingsRequestDto();
        dto.setNewConcertEmail(value);
        return dto;
    }

    private List<MarketingConsentHistory> savedHistories(int times) {
        ArgumentCaptor<MarketingConsentHistory> captor = ArgumentCaptor.forClass(MarketingConsentHistory.class);
        verify(marketingConsentHistoryRepository, times(times)).save(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void 새_공연_알림을_켜면_설정_화면_경로의_동의_이력이_한_줄_쌓인다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));

        userService.updateNotificationSettings(USER_ID, newConcertEmail(true));

        MarketingConsentHistory history = savedHistories(1).get(0);
        assertThat(history.getUserId()).isEqualTo(USER_ID);
        assertThat(history.getConsentType()).isEqualTo(ConsentType.NEW_CONCERT_EMAIL);
        assertThat(history.isAgreed()).isTrue();
        assertThat(history.getSource()).isEqualTo(ConsentSource.SETTINGS);
    }

    @Test
    void 새_공연_알림을_끄면_설정_화면_경로의_철회_이력이_쌓인다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));

        userService.updateNotificationSettings(USER_ID, newConcertEmail(true));
        userService.updateNotificationSettings(USER_ID, newConcertEmail(false));

        List<MarketingConsentHistory> histories = savedHistories(2);
        assertThat(histories.get(1).isAgreed()).isFalse();
        assertThat(histories.get(1).getSource()).isEqualTo(ConsentSource.SETTINGS);
    }

    @Test
    void 이미_켜진_상태에서_다시_켜면_이력이_쌓이지_않는다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));

        userService.updateNotificationSettings(USER_ID, newConcertEmail(true));
        userService.updateNotificationSettings(USER_ID, newConcertEmail(true));

        savedHistories(1);
    }

    @Test
    void 꺼진_상태에서_다시_끄면_이력이_쌓이지_않는다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));

        userService.updateNotificationSettings(USER_ID, newConcertEmail(false));

        verify(marketingConsentHistoryRepository, never()).save(any());
    }

    @Test
    void 새_공연_알림_값을_보내지_않고_다른_알림만_바꾸면_이력이_쌓이지_않는다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));
        NotificationSettingsRequestDto others = new NotificationSettingsRequestDto();
        others.setChatNotificationEmail(false);
        others.setSetlistResultEmail(false);

        userService.updateNotificationSettings(USER_ID, others);

        verify(marketingConsentHistoryRepository, never()).save(any());
    }

    @Test
    void 새_공연_알림을_받던_유저가_탈퇴하면_수신이_꺼지고_탈퇴_경로의_철회_이력이_쌓인다() {
        User user = testUser();
        user.updateNotificationSettings(null, null, null, true);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        userService.withdrawUser(USER_ID);

        assertThat(user.isNewConcertEmail()).isFalse();
        MarketingConsentHistory history = savedHistories(1).get(0);
        assertThat(history.getUserId()).isEqualTo(USER_ID);
        assertThat(history.getConsentType()).isEqualTo(ConsentType.NEW_CONCERT_EMAIL);
        assertThat(history.isAgreed()).isFalse();
        assertThat(history.getSource()).isEqualTo(ConsentSource.WITHDRAWAL);
    }

    @Test
    void 새_공연_알림을_받지_않던_유저가_탈퇴하면_이력이_쌓이지_않는다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));

        userService.withdrawUser(USER_ID);

        verify(marketingConsentHistoryRepository, never()).save(any());
    }

    @Test
    void 새_공연_알림을_받다가_탈퇴한_유저가_재가입하면_수신이_꺼진_상태로_시작한다() {
        User user = testUser();
        user.updateNotificationSettings(null, null, null, true);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        userService.withdrawUser(USER_ID);
        user.reactivate();

        assertThat(user.isNewConcertEmail()).isFalse();
    }

    // ── withdrawUser ─────────────────────────────────────────────────────

    @Test
    void 탈퇴하면_상태가_WITHDRAWN으로_바뀌고_채팅_탈퇴처리와_리프레시_토큰_삭제가_호출된다() {
        User user = testUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        userService.withdrawUser(USER_ID);

        assertThat(user.getStatus()).isEqualTo(Status.WITHDRAWN);
        verify(chatService).handleUserWithdrawn(USER_ID);
        verify(refreshTokenService).delete(USER_ID);
    }

    @Test
    void 탈퇴_시점에_동행글_하트_해시태그_관심아티스트_콘서트스크랩_셋리스트투표_예매알림이_정리된다() {
        User user = testUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        userService.withdrawUser(USER_ID);

        verify(companionHeartRepository).deleteAllByCompanionPost_User(user);
        verify(companionHeartRepository).deleteAllByUser(user);
        verify(companionPostRepository).deleteAllByUser(user);
        verify(userHashtagRepository).deleteAllByUser(user);
        verify(favoriteArtistRepository).deleteAllByUser(user);
        verify(concertScrapRepository).deleteAllByUser(user);
        verify(setlistVoteRepository).deleteAllByUser(user);
        verify(ticketAlarmRepository).deleteAllByUser(user);
    }

    @Test
    @DisplayName("개인정보 보관 사유가 없으면 탈퇴 즉시 카카오 회원번호·이메일을 지운다")
    void withdrawUser_WithNoRetentionReason_PurgesPiiImmediately() {
        User user = testUser();
        user.verifyEmail("user@example.com");
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        userService.withdrawUser(USER_ID);

        assertThat(user.getProviderId()).isNull();
        assertThat(user.getEmail()).isNull();
        assertThat(user.getPiiPurgeAt()).isNull();
    }

    @Test
    @DisplayName("차단당한 이력이 있으면 카카오 회원번호·이메일을 개인정보 보관기간 30일 동안 남기고 이메일 알림은 끈다")
    void withdrawUser_WhenBlocked_RetainsPiiFor30Days() {
        User user = testUser();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        user.verifyEmail("user@example.com");
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(blockRepository.existsByBlocked_Id(USER_ID)).thenReturn(true);

        userService.withdrawUser(USER_ID);

        assertThat(user.getProviderId()).isEqualTo("kakao-1");
        assertThat(user.getEmail()).isEqualTo("user@example.com");
        assertThat(user.getPiiPurgeAt()).isBetween(
                LocalDateTime.now().plusDays(30).minusMinutes(1), LocalDateTime.now().plusDays(30));
        assertThat(user.isChatNotificationEmail()).isFalse();
        assertThat(user.isSetlistResultEmail()).isFalse();
    }

    @Test
    @DisplayName("차단·제재·영구정지가 겹치면 가장 늦은 영구정지 5년을 개인정보 보관기간으로 정한다")
    void withdrawUser_WithMultipleReasons_UsesLatestDeadline() {
        User user = testUser();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        user.suspend(null);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(blockRepository.existsByBlocked_Id(USER_ID)).thenReturn(true);
        when(sanctionRecordRepository.existsByTargetUser_Id(USER_ID)).thenReturn(true);

        userService.withdrawUser(USER_ID);

        assertThat(user.getPiiPurgeAt()).isBetween(
                LocalDateTime.now().plusYears(5).minusMinutes(1), LocalDateTime.now().plusYears(5));
        assertThat(user.isSuspendedOnWithdraw()).isTrue();
    }

    @Test
    void 존재하지_않는_사용자를_탈퇴처리하면_USER_NOT_FOUND_예외를_던진다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.withdrawUser(USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    // ── isNicknameAvailable ──────────────────────────────────────────────

    @Test
    void 아무도_쓰지_않는_닉네임이면_사용_가능하다() {
        User user = testUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(userRepository.existsByNickname("새닉네임")).thenReturn(false);

        assertThat(userService.isNicknameAvailable(USER_ID, "새닉네임")).isTrue();
    }

    @Test
    void 다른_사용자가_이미_쓰고_있는_닉네임이면_사용_불가능하다() {
        User user = testUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(userRepository.existsByNickname("이미있음")).thenReturn(true);

        assertThat(userService.isNicknameAvailable(USER_ID, "이미있음")).isFalse();
    }

    @Test
    void 본인이_이미_쓰고_있는_닉네임을_그대로_확인하면_사용_가능하다() {
        User user = testUser();
        user.updateUserProfile("내닉네임", null);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        assertThat(userService.isNicknameAvailable(USER_ID, "내닉네임")).isTrue();
        // 본인 것과 같으면 중복 조회 자체를 할 필요가 없다
        verify(userRepository, org.mockito.Mockito.never()).existsByNickname(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void 존재하지_않는_사용자로_닉네임을_확인하면_USER_NOT_FOUND_예외를_던진다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.isNicknameAvailable(USER_ID, "아무닉네임"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    // ── completeOnboarding ───────────────────────────────────────────────
    // 요구사항: 생년월일·성별은 필수, 닉네임·프로필 이미지는 선택.
    // - 닉네임을 보내지 않으면 카카오 첫 로그인 때 받은 랜덤 닉네임을 그대로 쓴다. 보내면 중복 검사 후 바꾼다.
    // - 프로필 이미지는 업로드 API가 준 URL을 저장하고, 보내지 않으면 없음(null).
    // - v2: 관심 아티스트·성격도 기본 프로필 필수 항목. 각자 API로 먼저 1개 이상 저장해야 온보딩이 완료된다.

    // 관심 아티스트·성격을 이미 저장해 둔(온보딩 마지막 단계에 온) 신규 카카오 유저
    private User newKakaoUserWithRandomNickname() {
        User user = User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId("kakao-1")
                .status(Status.ACTIVE)
                .onboardingCompleted(false)
                .build();
        user.assignNickname("달빛군청");
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(favoriteArtistRepository.countByUser(user)).thenReturn(1);
        when(userHashtagRepository.countByUser(user)).thenReturn(1);
        return user;
    }

    @Test
    @DisplayName("관심 아티스트가 없으면 온보딩이 완료되지 않는다")
    void completeOnboarding_WithoutFavoriteArtist_Throws() throws Exception {
        // given
        User user = newKakaoUserWithRandomNickname();
        when(favoriteArtistRepository.countByUser(user)).thenReturn(0);

        // when & then
        assertThatThrownBy(() -> userService.completeOnboarding(USER_ID, onboarding("""
                {"birthDate": "2000-01-01", "gender": "FEMALE"}""")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.FAVORITE_ARTIST_REQUIRED);
        assertThat(user.isOnboardingCompleted()).isFalse();
    }

    @Test
    @DisplayName("성격이 없으면 온보딩이 완료되지 않는다")
    void completeOnboarding_WithoutHashtag_Throws() throws Exception {
        // given
        User user = newKakaoUserWithRandomNickname();
        when(userHashtagRepository.countByUser(user)).thenReturn(0);

        // when & then
        assertThatThrownBy(() -> userService.completeOnboarding(USER_ID, onboarding("""
                {"birthDate": "2000-01-01", "gender": "FEMALE"}""")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.HASHTAG_REQUIRED);
        assertThat(user.isOnboardingCompleted()).isFalse();
    }

    private static OnboardingRequestDto onboarding(String json) throws Exception {
        return new ObjectMapper().findAndRegisterModules().readValue(json, OnboardingRequestDto.class);
    }

    @Test
    @DisplayName("닉네임 없이 온보딩하면 가입 때 받은 랜덤 닉네임을 그대로 쓰고 온보딩이 완료된다")
    void completeOnboarding_WithoutNickname_KeepsRandomNickname() throws Exception {
        // given
        User user = newKakaoUserWithRandomNickname();

        // when
        userService.completeOnboarding(USER_ID, onboarding("""
                {"birthDate": "2000-01-01", "gender": "FEMALE"}"""));

        // then
        assertThat(user.getNickname()).isEqualTo("달빛군청");
        assertThat(user.isOnboardingCompleted()).isTrue();
        assertThat(user.getProfileImageUrl()).isNull();
    }

    @Test
    @DisplayName("닉네임과 프로필 이미지를 보내면 그 값으로 온보딩이 완료된다")
    void completeOnboarding_WithNicknameAndImage_SavesBoth() throws Exception {
        // given
        User user = newKakaoUserWithRandomNickname();
        when(userRepository.existsByNickname("유우리팬")).thenReturn(false);

        // when
        userService.completeOnboarding(USER_ID, onboarding("""
                {"nickname": "유우리팬", "birthDate": "2000-01-01", "gender": "FEMALE",
                 "profileImageUrl": "https://cdn.loop.io.kr/profiles/1/a.png"}"""));

        // then
        assertThat(user.getNickname()).isEqualTo("유우리팬");
        assertThat(user.getProfileImageUrl()).isEqualTo("https://cdn.loop.io.kr/profiles/1/a.png");
    }

    @Test
    @DisplayName("다른 사용자가 쓰는 닉네임으로 온보딩하면 409이고 랜덤 닉네임은 그대로다")
    void completeOnboarding_WithTakenNickname_ThrowsDuplicate() throws Exception {
        // given
        User user = newKakaoUserWithRandomNickname();
        when(userRepository.existsByNickname("이미있음")).thenReturn(true);

        // when & then
        assertThatThrownBy(() -> userService.completeOnboarding(USER_ID, onboarding("""
                {"nickname": "이미있음", "birthDate": "2000-01-01", "gender": "FEMALE"}""")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.DUPLICATE_NICKNAME);
        assertThat(user.getNickname()).isEqualTo("달빛군청");
        assertThat(user.isOnboardingCompleted()).isFalse();
    }

    @Test
    @DisplayName("프로필 이미지를 빈 문자열로 보내면 없음(null)으로 저장된다")
    void completeOnboarding_WithBlankImage_SavesNull() throws Exception {
        // given
        User user = newKakaoUserWithRandomNickname();

        // when
        userService.completeOnboarding(USER_ID, onboarding("""
                {"birthDate": "2000-01-01", "gender": "FEMALE", "profileImageUrl": ""}"""));

        // then
        assertThat(user.getProfileImageUrl()).isNull();
    }

    // ── agreeToTerms ──────────────────────────────────────────────────────

    @Test
    void 필수_약관에_모두_동의하면_저장된다() {
        User user = testUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        userService.agreeToTerms(USER_ID, new TermsAgreementRequestDto(true, true, true, false));

        assertThat(user.isAgreementsCompleted()).isTrue();
        assertThat(user.isProfileInfoAgreed()).isFalse();
    }

    @Test
    void 만_14세_이상_동의가_false면_AGREEMENT_REQUIRED_예외를_던진다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));

        assertThatThrownBy(() -> userService.agreeToTerms(USER_ID, new TermsAgreementRequestDto(false, true, true, true)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.AGREEMENT_REQUIRED);
    }

    @Test
    void 이용약관_동의가_false면_AGREEMENT_REQUIRED_예외를_던진다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));

        assertThatThrownBy(() -> userService.agreeToTerms(USER_ID, new TermsAgreementRequestDto(true, false, true, true)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.AGREEMENT_REQUIRED);
    }

    @Test
    void 개인정보_수집동의가_false면_AGREEMENT_REQUIRED_예외를_던진다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(testUser()));

        assertThatThrownBy(() -> userService.agreeToTerms(USER_ID, new TermsAgreementRequestDto(true, true, false, true)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.AGREEMENT_REQUIRED);
    }

    @Test
    void 존재하지_않는_사용자면_약관동의시_USER_NOT_FOUND_예외를_던진다() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.agreeToTerms(USER_ID, new TermsAgreementRequestDto(true, true, true, true)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }
}
