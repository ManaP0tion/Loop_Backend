package com.loop.loop_backend.User.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * 광고성 정보 수신 동의·철회 이력 (정보통신망법 제50조: 처리 결과 통지, 2년마다 수신 동의 확인의 근거).
 * 값이 실제로 바뀔 때만 한 줄씩 쌓고 수정·삭제하지 않는다. 현재 상태는 users 쪽 플래그가 기준.
 * 탈퇴 후에도 남는 증빙이라 user_id는 FK 없이 숫자로만 두고 이메일 같은 개인정보는 저장하지 않는다.
 */
@Entity
@Table(name = "marketing_consent_history", indexes = {
        @Index(name = "idx_mch_user_type_created", columnList = "user_id, consent_type, created_at")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MarketingConsentHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    // varchar 명시: MySQL enum 타입이면 값을 추가할 때마다 ALTER가 필요해서
    @Enumerated(EnumType.STRING)
    @Column(name = "consent_type", nullable = false, length = 30, columnDefinition = "varchar(30)")
    private ConsentType consentType;

    // true = 동의, false = 철회
    @Column(name = "agreed", nullable = false)
    private boolean agreed;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20, columnDefinition = "varchar(20)")
    private ConsentSource source;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private MarketingConsentHistory(Long userId, ConsentType consentType, boolean agreed, ConsentSource source) {
        this.userId = userId;
        this.consentType = consentType;
        this.agreed = agreed;
        this.source = source;
    }

    public static MarketingConsentHistory of(Long userId, ConsentType consentType, boolean agreed, ConsentSource source) {
        return new MarketingConsentHistory(userId, consentType, agreed, source);
    }
}
