package com.loop.loop_backend.User.service;

import com.loop.loop_backend.Block.repository.BlockRepository;
import com.loop.loop_backend.Chat.service.ChatService;
import com.loop.loop_backend.CompanionHeart.repository.CompanionHeartRepository;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.ConcertScrap.repository.ConcertScrapRepository;
import com.loop.loop_backend.FavoriteArtist.repository.FavoriteArtistRepository;
import com.loop.loop_backend.HashTag.repository.UserHashtagRepository;
import com.loop.loop_backend.Report.repository.SanctionRecordRepository;
import com.loop.loop_backend.Setlist.repository.SetlistVoteRepository;
import com.loop.loop_backend.Storage.dto.ImageUploadResponseDto;
import com.loop.loop_backend.Storage.service.S3StorageService;
import com.loop.loop_backend.TicketAlarm.repository.TicketAlarmRepository;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.ConsentSource;
import com.loop.loop_backend.User.domain.ConsentType;
import com.loop.loop_backend.User.domain.MarketingConsentHistory;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.MarketingConsentHistoryRepository;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.User.dto.*;
import com.loop.loop_backend.auth.service.RefreshTokenService;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserServiceImpl implements UserService {

    /** 현재 약관 버전. 약관이 개정되면 올린다 — 동의 시점에 User.termsVersion으로 저장된다. */
    public static final String CURRENT_TERMS_VERSION = "v2";

    private final UserRepository userRepository;
    private final UserHashtagRepository userHashtagRepository;
    private final FavoriteArtistRepository favoriteArtistRepository;
    private final CompanionPostRepository companionPostRepository;
    private final CompanionHeartRepository companionHeartRepository;
    private final ConcertScrapRepository concertScrapRepository;
    private final SetlistVoteRepository setlistVoteRepository;
    private final TicketAlarmRepository ticketAlarmRepository;
    private final PasswordEncoder passwordEncoder;
    private final S3StorageService s3StorageService;
    private final ChatService chatService;
    private final RefreshTokenService refreshTokenService;
    private final BlockRepository blockRepository;
    private final SanctionRecordRepository sanctionRecordRepository;
    private final MarketingConsentHistoryRepository marketingConsentHistoryRepository;

//    @Override
//    @Transactional
//    public UserResponseDto registerEmail(UserRegisterRequestDto requestDto) {
//        if (userRepository.existsByUserId(requestDto.getUserId())) {
//            throw new BusinessException(ErrorCode.DUPLICATE_USER_ID);
//        }
//        if (requestDto.getEmail() != null && userRepository.existsByEmail(requestDto.getEmail())) {
//            throw new BusinessException(ErrorCode.DUPLICATE_EMAIL);
//        }
//
//        User user = User.builder()
//                .authProvider(AuthProvider.EMAIL)
//                .status(Status.ACTIVE)
//                .onboardingCompleted(true)
//                .build();
//
//        return new UserResponseDto(userRepository.save(user));
//    }


    @Override
    public UserResponseDto getUserById(Long id) {
        return toResponseDto(findUserOrThrow(id));
    }

    @Override
    public UserResponseDto getUserByUserId(String userId) {
        User user = userRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        return toResponseDto(user);
    }

    @Override
    public List<UserResponseDto> getAllUsers() {
        return userRepository.findAll().stream()
                .map(this::toResponseDto)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional
    public UserResponseDto updateProfile(Long id, UserUpdateRequestDto requestDto) {
        User user = findUserOrThrow(id);
        checkNicknameAvailable(user, requestDto.getNickname());
        user.updateUserProfile(requestDto.getNickname(), requestDto.getProfileImageUrl());
        return toResponseDto(user);
    }

    @Override
    @Transactional
    public UserResponseDto completeOnboarding(Long id, OnboardingRequestDto requestDto) {
        User user = findUserOrThrow(id);

        if (user.isOnboardingCompleted()) {
            throw new BusinessException(ErrorCode.ONBOARDING_ALREADY_COMPLETED);
        }
        // 관심 아티스트·성격은 각자 API로 먼저 저장하고, 온보딩은 기본 프로필의 마지막 단계로 호출한다
        if (favoriteArtistRepository.countByUser(user) == 0) {
            throw new BusinessException(ErrorCode.FAVORITE_ARTIST_REQUIRED);
        }
        if (userHashtagRepository.countByUser(user) == 0) {
            throw new BusinessException(ErrorCode.HASHTAG_REQUIRED);
        }

        // 닉네임을 보내지 않으면 가입 때 받은 랜덤 닉네임을 그대로 쓴다
        if (requestDto.getNickname() != null) {
            checkNicknameAvailable(user, requestDto.getNickname());
        }
        user.completeOnboarding(requestDto.getNickname(), requestDto.getBirthDate(), requestDto.getGender(),
                requestDto.getProfileImageUrl());
        return toResponseDto(user);
    }

    @Override
    @Transactional
    public UserResponseDto agreeToTerms(Long id, TermsAgreementRequestDto requestDto) {
        User user = findUserOrThrow(id);

        if (!requestDto.isAge14Agreed() || !requestDto.isTermsAgreed() || !requestDto.isPrivacyAgreed()) {
            throw new BusinessException(ErrorCode.AGREEMENT_REQUIRED);
        }

        user.agreeToTerms(requestDto.isAge14Agreed(), requestDto.isTermsAgreed(),
                requestDto.isPrivacyAgreed(), requestDto.isProfileInfoAgreed(), CURRENT_TERMS_VERSION);
        return toResponseDto(user);
    }

    private void checkNicknameAvailable(User user, String nickname) {
        if (isNicknameTaken(user, nickname)) {
            throw new BusinessException(ErrorCode.DUPLICATE_NICKNAME);
        }
    }

    @Override
    public boolean isNicknameAvailable(Long id, String nickname) {
        return !isNicknameTaken(findUserOrThrow(id), nickname);
    }

    // 본인이 이미 쓰고 있는 닉네임은 "중복"으로 치지 않는다 (수정 시 그대로 두는 경우 포함)
    private boolean isNicknameTaken(User user, String nickname) {
        return !nickname.equals(user.getNickname()) && userRepository.existsByNickname(nickname);
    }

    @Override
    @Transactional
    public UserResponseDto updateNotificationSettings(Long id, NotificationSettingsRequestDto requestDto) {
        User user = findUserOrThrow(id);
        boolean newConcertEmailBefore = user.isNewConcertEmail();
        user.updateNotificationSettings(requestDto.getConcertReminderEmail(), requestDto.getChatNotificationEmail(),
                requestDto.getSetlistResultEmail(), requestDto.getNewConcertEmail());
        // 광고성 수신 동의 이력: 값이 실제로 바뀔 때만 남긴다(같은 값 재요청은 처음 동의 시각을 유지)
        if (user.isNewConcertEmail() != newConcertEmailBefore) {
            marketingConsentHistoryRepository.save(MarketingConsentHistory.of(
                    id, ConsentType.NEW_CONCERT_EMAIL, user.isNewConcertEmail(), ConsentSource.SETTINGS));
        }
        return toResponseDto(user);
    }

    private UserResponseDto toResponseDto(User user) {
        List<UserResponseDto.HashtagSummary> hashtags = userHashtagRepository.findAllByUser(user).stream()
                .map(tag -> new UserResponseDto.HashtagSummary(tag.getId(), tag.getTag()))
                .toList();
        List<UserResponseDto.ArtistSummary> favoriteArtists = favoriteArtistRepository.findAllByUser(user).stream()
                .map(fa -> new UserResponseDto.ArtistSummary(
                        fa.getId(), fa.getArtist().getId(), fa.getArtist().getName(), fa.getArtist().getImageUrl()))
                .toList();
        return new UserResponseDto(user, hashtags, favoriteArtists);
    }


    @Override
    @Transactional
    public void changePassword(Long id, PasswordChangeRequestDto requestDto) {
        User user = findUserOrThrow(id);

        if (user.getAuthProvider() != AuthProvider.EMAIL) {
            throw new BusinessException(ErrorCode.SOCIAL_LOGIN_NO_PASSWORD);
        }
        if (!passwordEncoder.matches(requestDto.getCurrentPassword(), user.getPassword())) {
            throw new BusinessException(ErrorCode.INVALID_PASSWORD);
        }
        if (!requestDto.getNewPassword().equals(requestDto.getNewPasswordConfirm())) {
            throw new BusinessException(ErrorCode.PASSWORD_CONFIRM_MISMATCH);
        }
        if (passwordEncoder.matches(requestDto.getNewPassword(), user.getPassword())) {
            throw new BusinessException(ErrorCode.SAME_AS_CURRENT_PASSWORD);
        }

        user.changePassword(passwordEncoder.encode(requestDto.getNewPassword()));
    }

    @Override
    @Transactional
    public void withdrawUser(Long id) {
        User user = findUserOrThrow(id);
        chatService.handleUserWithdrawn(id);

        // 탈퇴 시점에 잔존 데이터를 정리한다 (재가입 여부와 무관하게 즉시 정리).
        // 삭제 순서 주의: 내 글을 참조하는 하트부터 지운 뒤에 글을 지워야 FK 위반이 안 남
        // 차단(Block)은 재가입해도 유지되어야 하므로 여기서 지우지 않는다
        companionHeartRepository.deleteAllByCompanionPost_User(user);
        companionHeartRepository.deleteAllByUser(user);
        companionPostRepository.deleteAllByUser(user);
        userHashtagRepository.deleteAllByUser(user);
        favoriteArtistRepository.deleteAllByUser(user);
        concertScrapRepository.deleteAllByUser(user);
        setlistVoteRepository.deleteAllByUser(user);
        ticketAlarmRepository.deleteAllByUser(user);

        // 수신 중이던 광고성 메일은 탈퇴로 철회된다 (OFF 전환은 withdraw()에서)
        if (user.isNewConcertEmail()) {
            marketingConsentHistoryRepository.save(MarketingConsentHistory.of(
                    id, ConsentType.NEW_CONCERT_EMAIL, false, ConsentSource.WITHDRAWAL));
        }
        user.withdraw(piiPurgeAt(user, LocalDateTime.now()));
        refreshTokenService.delete(id);
    }

    /**
     * 탈퇴 후 카카오 회원번호·이메일의 개인정보 보관기간 (개인정보 처리방침). 기산점은 탈퇴일, 사유가 여럿이면 가장 늦은 날.
     * 차단당한 이력 30일, 제재 이력 1년, 영구정지 5년, 정지 중이면 최소 정지 만료일까지. 사유가 없으면 null(즉시 삭제).
     */
    private LocalDateTime piiPurgeAt(User user, LocalDateTime now) {
        LocalDateTime purgeAt = null;
        if (blockRepository.existsByBlocked_Id(user.getId())) purgeAt = later(purgeAt, now.plusDays(30));
        if (sanctionRecordRepository.existsByTargetUser_Id(user.getId())) purgeAt = later(purgeAt, now.plusYears(1));
        if (user.getStatus() == Status.SUSPENDED) {
            LocalDateTime until = user.getSuspendedUntil();
            purgeAt = later(purgeAt, until == null ? now.plusYears(5) : until);
        }
        return purgeAt;
    }

    private static LocalDateTime later(LocalDateTime a, LocalDateTime b) {
        return a == null || b.isAfter(a) ? b : a;
    }

    private User findUserOrThrow(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }

    @Override
    public ImageUploadResponseDto uploadProfileImage(Long id, MultipartFile file) {
        findUserOrThrow(id);
        String url = s3StorageService.uploadPublic("profiles", id, file);
        return new ImageUploadResponseDto(url);
    }
}