package com.loop.loop_backend.User.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.*;
import lombok.*;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;

@Entity
@Table(name = "users",
        uniqueConstraints = @UniqueConstraint(name = "uq_provider", columnNames = {"auth_provider", "provider_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@BatchSize(size = 20)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_provider", nullable = false, length = 10)
    private AuthProvider authProvider;

    @Column(name = "onboarding_completed", nullable = false)
    private boolean onboardingCompleted;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 10)
    @org.hibernate.annotations.ColumnDefault("'USER'")
    private Role role;

    // 정지 자동 해제 시각 (SUSPENDED 상태에서만 의미). null 이면 영구정지.
    @Column(name = "suspended_until")
    private LocalDateTime suspendedUntil;

    // 추후 확장 대비
    @Column(name = "user_id", length = 50, unique = true)
    private String userId;
    // 추후 확장 대비
    @Column(name = "password", length = 255)
    private String password;
    // 이메일 인증 완료 시 저장됨 (고객센터 문의 답변 등에 사용)
    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "provider_id", length = 255)
    private String providerId;

    @Size(max = 5, message = "닉네임은 5자 이하여야 합니다.")
    @Pattern(regexp = "^[a-zA-Z0-9가-힣]+$", message = "닉네임에 특수문자를 사용할 수 없습니다.")
    @Column(name = "nickname", length = 50, unique = true)
    private String nickname;

    @Past(message = "생년월일은 과거 날짜여야 합니다.")
    @Column(name = "birth_date")
    private LocalDate birthDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "gender", length = 10)
    private Gender gender;

    @Column(name = "profile_image_url")
    private String profileImageUrl;

    // 연관관계 연결 전
    @Column(name = "blocked_user_id")
    private Long blockedUserId;

    // 예매 알림 메일 전체 on/off. 꺼져 있으면 공연별 예매 알림(TicketAlarm)을 켜 둬도 보내지 않는다(공연별 설정은 그대로 남는다).
    // 공연별 알림을 켜는 것 자체가 신청이라 기본 ON. 이름은 예전 동행 기반 공연 리마인더 설정을 재활용해서 남았다
    // columnDefinition: 기존 행이 있는 테이블에 컬럼을 추가할 때 true로 채우려고(ddl-auto update)
    @Column(name = "concert_reminder_email", nullable = false, columnDefinition = "boolean default true")
    private boolean concertReminderEmail = true;

    // 미확인 채팅 알림 메일. 기본 ON - 서비스 알림이라 처음부터 받게 한다.
    // 이메일이 없으면 발송 대상에서 빠지므로(findDailyUnreadDigest) 이메일을 등록한 뒤부터 실제로 받는다
    @Column(name = "chat_notification_email", nullable = false)
    private boolean chatNotificationEmail = true;

    // 셋리스트 결과 메일(NO.69). 기본 ON(PRD 5-7) - 실제 발송은 투표 후 수신 동의 + 이메일 인증까지 해야 된다
    // columnDefinition: 기존 행이 있는 테이블에 컬럼을 추가할 때 true로 채우려고(ddl-auto update)
    @Column(name = "setlist_result_email", nullable = false, columnDefinition = "boolean default true")
    private boolean setlistResultEmail = true;

    // 새 공연 알림 메일(NO.47). 모든 사용자에게 가는 홍보성 알림이라 기본 OFF - 사용자가 직접 켜야 받는다
    // columnDefinition: 기존 행이 있는 테이블에 컬럼을 추가할 때 false로 채우려고(ddl-auto update)
    @Column(name = "new_concert_email", nullable = false, columnDefinition = "boolean default false")
    private boolean newConcertEmail = false;

    // 약관 동의 (첫 로그인 시 저장) - 나이/이용약관/개인정보 수집은 필수, 프로필 정보 수집은 선택
    @Column(name = "age14_agreed", nullable = false)
    private boolean age14Agreed;
    @Column(name = "terms_agreed", nullable = false)
    private boolean termsAgreed;
    @Column(name = "privacy_agreed", nullable = false)
    private boolean privacyAgreed;
    @Column(name = "profile_info_agreed", nullable = false)
    private boolean profileInfoAgreed;

    // 필수 약관(나이/이용약관/개인정보) 동의를 모두 마쳤는지 - onboardingCompleted와 같은 패턴
    @Column(name = "agreements_completed", nullable = false)
    private boolean agreementsCompleted;

    @Column(name = "agreed_at")
    private LocalDateTime agreedAt;

    // 동의 시점의 약관 버전 (예: "v2", "v3"). 기존 동의 완료 건은 마이그레이션으로 "v2" 세팅.
    @Column(name = "terms_version", length = 10)
    private String termsVersion;

    // 탈퇴 후 카카오 회원번호(providerId)·이메일을 지울 시각. 차단·제재 이력 때문에 개인정보 보관기간이 있을 때만 값이 있다(개인정보 처리방침).
    // WithdrawnPiiPurgeScheduler가 이 시각이 지나면 지운다
    @Column(name = "pii_purge_at")
    private LocalDateTime piiPurgeAt;

    // 정지 중에 탈퇴했는지. 개인정보 보관기간 안에 재가입하면 정지를 이어 간다(suspendedUntil은 탈퇴 때 남겨 둔다)
    // columnDefinition: 기존 행이 있는 테이블에 컬럼을 추가할 때 false로 채우려고(ddl-auto update)
    @Column(name = "suspended_on_withdraw", nullable = false, columnDefinition = "boolean default false")
    private boolean suspendedOnWithdraw = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    private User(AuthProvider authProvider, String providerId,Status status, boolean onboardingCompleted, Role role) {
        this.authProvider = authProvider;
        this.providerId = providerId;
        this.status = status != null ? status : Status.ACTIVE;
        this.role = role != null ? role : Role.USER;
        this.onboardingCompleted = onboardingCompleted;
    }

    public void updateUserProfile(String nickname, String profileImageUrl) {
        this.nickname = nickname;
        this.profileImageUrl = profileImageUrl;
    }

    public void completeOnboarding(String nickname, LocalDate birthDate, Gender gender) {
        completeOnboarding(nickname, birthDate, gender, null);
    }

    /**
     * 온보딩 완료. nickname이 null이면 가입 때 받은 랜덤 닉네임을 그대로 쓴다.
     * 프로필 이미지는 업로드 API가 준 URL을 그대로 받는다(빈 값이면 없음).
     */
    public void completeOnboarding(String nickname, LocalDate birthDate, Gender gender, String profileImageUrl) {
        if (nickname != null) this.nickname = nickname;
        if (this.nickname == null) {
            throw new IllegalArgumentException("닉네임 없이 온보딩을 완료할 수 없다");
        }
        this.birthDate = birthDate;
        this.gender = gender;
        this.profileImageUrl = profileImageUrl == null || profileImageUrl.isBlank() ? null : profileImageUrl;
        this.onboardingCompleted = true;
    }

    /** 카카오 첫 로그인(재가입 포함) 때 받은 랜덤 닉네임. 온보딩·프로필 수정에서 바꿀 수 있다. */
    public void assignNickname(String nickname) {
        this.nickname = nickname;
    }

    public void verifyEmail(String email) {
        this.email = email;
    }

    /** 카카오가 인증해 준 이메일. 사용자가 직접 인증한 이메일이 있으면 덮어쓰지 않는다. */
    public void linkKakaoEmail(String email) {
        if (this.email == null) this.email = email;
    }

    // 이메일 인증 완료 여부를 별도 플래그 없이 email 존재 여부로 판단
    // (email은 인증 코드 확인(verifyEmail) 또는 카카오가 인증한 이메일(linkKakaoEmail)로만 세팅됨)
    public boolean isEmailVerified() {
        return email != null;
    }

    // 필수 항목(age14/terms/privacy) 검증은 서비스 계층에서 하고, 여기선 값 반영만 한다
    public void agreeToTerms(boolean age14Agreed, boolean termsAgreed, boolean privacyAgreed,
                             boolean profileInfoAgreed, String termsVersion) {
        this.age14Agreed = age14Agreed;
        this.termsAgreed = termsAgreed;
        this.privacyAgreed = privacyAgreed;
        this.profileInfoAgreed = profileInfoAgreed;
        this.agreementsCompleted = age14Agreed && termsAgreed && privacyAgreed;
        this.agreedAt = LocalDateTime.now();
        this.termsVersion = termsVersion;
    }

    public void changePassword(String encodedPassword) {
        this.password = encodedPassword;
    }

    /** dev 전용: 테스트 유저에 로그인 자격(userId/password) 주입. */
    public void assignEmailCredentials(String userId, String encodedPassword) {
        this.userId = userId;
        this.password = encodedPassword;
    }

    public AgeGroup getAgeGroup() {
        return AgeGroup.from(this.birthDate);
    }

    public Integer getAge() {
        return this.birthDate != null
                ? Period.between(this.birthDate, LocalDate.now()).getYears()
                : null;
    }

    /** 개인정보 보관 사유가 없는 탈퇴 - 카카오 회원번호·이메일까지 즉시 삭제 */
    public void withdraw() {
        withdraw(null);
    }

    /**
     * 탈퇴. piiPurgeAt이 null이면 카카오 회원번호·이메일을 즉시 지우고, 아니면 그때까지 남긴다
     * (개인정보 보관기간 안에 재가입하면 같은 계정으로 연결돼 차단·제재가 이어진다). 나머지 개인정보는 즉시 삭제.
     */
    public void withdraw(LocalDateTime piiPurgeAt) {
        this.suspendedOnWithdraw = this.status == Status.SUSPENDED;
        this.status = Status.WITHDRAWN;
        this.piiPurgeAt = piiPurgeAt;
        if (piiPurgeAt == null) {
            this.providerId = null;
            this.email = null;
        }
        // 개인정보 보관기간에 남겨 둔 이메일로 메일이 가지 않게 알림을 모두 끈다(재가입하면 기본값으로 되돌린다)
        this.concertReminderEmail = false;
        this.chatNotificationEmail = false;
        this.setlistResultEmail = false;
        this.newConcertEmail = false;
        this.nickname = null;
        this.birthDate = null;
        this.gender = null;
        this.profileImageUrl = null;
        this.userId = null;
        this.password = null;
    }

    public void reactivate() {
        reactivate(false);
    }

    /**
     * 탈퇴 계정 재가입: 같은 계정을 살리되 온보딩부터 새로 하도록 초기화 (약관 동의도 다시 받아야 함).
     * 정지 중에 탈퇴했고 정지가 아직 안 끝났으면(영구 포함) 정지 상태로 되돌린다.
     * emailTakenByOther: 개인정보 보관기간 중에 다른 계정이 같은 이메일을 인증했으면 그쪽이 우선 - 이쪽은 이메일을 다시 인증한다
     */
    public void reactivate(boolean emailTakenByOther) {
        boolean stillSuspended = suspendedOnWithdraw
                && (suspendedUntil == null || suspendedUntil.isAfter(LocalDateTime.now()));
        this.status = stillSuspended ? Status.SUSPENDED : Status.ACTIVE;
        if (!stillSuspended) this.suspendedUntil = null;
        this.suspendedOnWithdraw = false;
        this.piiPurgeAt = null;
        if (emailTakenByOther) this.email = null;
        this.concertReminderEmail = true;
        this.chatNotificationEmail = true;
        this.setlistResultEmail = true;
        this.newConcertEmail = false;
        this.onboardingCompleted = false;
        this.nickname = null;
        this.birthDate = null;
        this.gender = null;
        this.age14Agreed = false;
        this.termsAgreed = false;
        this.privacyAgreed = false;
        this.profileInfoAgreed = false;
        this.agreementsCompleted = false;
        this.agreedAt = null;
        this.termsVersion = null;
    }

    public void updateNotificationSettings(Boolean concertReminderEmail, Boolean chatNotificationEmail,
                                           Boolean setlistResultEmail, Boolean newConcertEmail) {
        if (concertReminderEmail != null) this.concertReminderEmail = concertReminderEmail;
        if (chatNotificationEmail != null) this.chatNotificationEmail = chatNotificationEmail;
        if (setlistResultEmail != null) this.setlistResultEmail = setlistResultEmail;
        if (newConcertEmail != null) this.newConcertEmail = newConcertEmail;
    }

    // 관리자 조작
    public void suspend(LocalDateTime until) {
        this.status = Status.SUSPENDED;
        this.suspendedUntil = until;   // null 이면 영구
    }

    public void liftSuspension() {
        this.status = Status.ACTIVE;
        this.suspendedUntil = null;
    }

    // suspendedUntil 지났으면 true. null(영구) 이면 false.
    public boolean isSuspensionExpired() {
        return status == Status.SUSPENDED && suspendedUntil != null && suspendedUntil.isBefore(LocalDateTime.now());
    }

    public void changeRole(Role role) {
        this.role = role;
    }

    public void updateBirthAndGender(java.time.LocalDate birthDate, Gender gender) {
        if (birthDate != null) this.birthDate = birthDate;
        if (gender != null) this.gender = gender;
    }
}