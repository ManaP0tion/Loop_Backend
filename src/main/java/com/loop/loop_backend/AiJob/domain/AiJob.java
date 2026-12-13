package com.loop.loop_backend.AiJob.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * AI 워커가 가져가 처리하는 작업 하나.
 * Backend가 AI를 부르지 않고, 워커(PM PC 등 공유기 뒤)가 claim으로 가져가 result로 보고한다.
 *
 * <p>상태 흐름: PENDING → (claim) RUNNING → (결과 보고) DONE / FAILED.
 * RUNNING인데 lease가 지나면 시도 횟수에 따라 PENDING으로 되돌리거나 FAILED(LEASE_EXPIRED)로 끝낸다.
 * 관리자는 PENDING·RUNNING 작업을 취소(CANCELED)할 수 있다.
 *
 * <p>claim(PENDING → RUNNING)은 두 워커에 같은 작업을 주지 않도록 리포지토리의 조건부 UPDATE로 한다(엔티티 메서드 없음).
 * 그 UPDATE도 version을 올려, 같은 행을 엔티티로 고치던 쪽(결과 보고·만료 처리)이 충돌을 알아차리게 한다.
 *
 * <p>concert_id·performance_id에 FK를 걸지 않는다 - 공연·출연 정보 삭제를 막지 않고, 작업 기록은 이력으로 남긴다.
 * payload·result는 Backend가 해석하지 않는 JSON 문자열이다(형식은 AI 서버 API가 정한다).
 */
@Entity
@Table(name = "ai_job", indexes = {
        @Index(name = "idx_ai_job_status_created", columnList = "status, created_at"),
        @Index(name = "idx_ai_job_target", columnList = "type, concert_id, status")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AiJob {

    /** 워커가 이 시간 안에 결과를 보고해야 한다. 작업 하나가 20~60초라 넉넉히 둔다. */
    public static final Duration LEASE_DURATION = Duration.ofMinutes(10);

    /** 시간 초과로 다시 내주는 것까지 포함한 최대 시도 횟수. 이만큼 시도하고도 시간 초과면 FAILED. */
    public static final int MAX_ATTEMPTS = 2;

    /** Backend만 붙이는 실패 코드. 워커가 직접 보고한 실패와 구분해 늦게 온 결과로 덮어쓸 수 있게 한다. */
    public static final String LEASE_EXPIRED = "LEASE_EXPIRED";
    private static final String LEASE_EXPIRED_MESSAGE = "AI 워커가 시간 안에 결과를 보내지 않았습니다. 워커가 켜져 있는지 확인해 주세요.";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // enum 컬럼은 varchar를 명시한다 - 그대로 두면 Hibernate 6 MySQL 방언이 네이티브 enum('A','B')을 만들고,
    // ddl-auto: update는 기존 컬럼을 바꾸지 않아 값을 추가하면(예: CANCELED) 저장할 때 "Data truncated"가 난다.
    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, columnDefinition = "varchar(30)")
    private AiJobType type;

    @Column(name = "concert_id", nullable = false)
    private Long concertId;

    // 셋리스트(SETLIST_ACTUAL)만 쓴다 - 셋리스트는 출연 정보 단위라 페스티벌은 셋리 투표 대상마다 작업이 따로 있다. 다른 종류는 null.
    // 인덱스는 (type, concert_id, ...)로 찾고 같은 공연의 작업은 몇 건뿐이라 이 컬럼은 그 안에서 거른다.
    @Column(name = "performance_id")
    private Long performanceId;

    // LONGTEXT를 명시한다 - @Lob만 두면 Hibernate 6 MySQL 방언이 기본 길이(255)로 tinytext를 만들어
    // 255바이트를 넘는 JSON(공연 정보 payload, AI 결과)이 "Data too long"으로 저장되지 않는다. H2는 clob 별칭으로 받는다.
    @Lob
    @Column(name = "payload", nullable = false, columnDefinition = "LONGTEXT")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "varchar(20)")
    private AiJobStatus status;

    @Lob
    @Column(name = "result", columnDefinition = "LONGTEXT")
    private String result;

    // 워커의 분석 정보(출처·토큰·소요 시간·실패 원인 등) JSON. 내부 추적용이라 어드민 응답에는 내보내지 않는다
    @Lob
    @Column(name = "meta", columnDefinition = "LONGTEXT")
    private String meta;

    // 워커가 새 코드를 추가해도 Backend를 고치지 않도록 enum이 아닌 문자열로 둔다
    @Column(name = "error_code", length = 50)
    private String errorCode;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    // 어드민 "다시 시도" 버튼 표시용
    @Column(name = "error_retryable")
    private Boolean errorRetryable;

    // 담당 워커. PENDING으로 되돌려도 지우지 않는다 - 늦게 온 결과가 "직전 담당"의 것인지 확인용
    @Column(name = "worker_id", length = 100)
    private String workerId;

    @Column(name = "lease_until")
    private LocalDateTime leaseUntil;

    // 0으로 시작, claim마다 +1. PENDING으로 되돌려도 지우지 않는다 - 늦게 온 결과가 "직전 시도"의 것인지 확인용
    @Column(name = "attempt", nullable = false)
    private int attempt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    // 작업을 만든 관리자 ID
    @Column(name = "created_by", nullable = false)
    private Long createdBy;

    // 작업을 취소한 관리자 ID
    @Column(name = "canceled_by")
    private Long canceledBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    private AiJob(AiJobType type, Long concertId, Long performanceId, String payload, Long createdBy) {
        this.type = type;
        this.concertId = concertId;
        this.performanceId = performanceId;
        this.payload = payload;
        this.createdBy = createdBy;
        this.status = AiJobStatus.PENDING;
        this.attempt = 0;
    }

    /** performanceId는 셋리스트만 쓰고 다른 종류는 null. */
    public static AiJob create(AiJobType type, Long concertId, Long performanceId, String payload, Long createdBy) {
        return new AiJob(type, concertId, performanceId, payload, createdBy);
    }

    /**
     * 이 워커의 이 시도 결과를 받을지.
     *
     * <p>담당(또는 직전 담당) 워커이고 시도 번호가 지금과 같아야 한다. 새로 claim되면 attempt가 반드시 오르므로,
     * 둘이 같다는 것만으로 "다른 워커(또는 재시작한 같은 워커)가 지금 잡고 있지 않음"이 보장된다.
     * 그 위에서 결과가 아직 확정되지 않은 상태면 받는다 - 돈 들여 만든 결과라 되도록 버리지 않는다.
     * <ul>
     *   <li>RUNNING: lease가 지났어도 받는다</li>
     *   <li>PENDING: 시간 초과로 되돌려졌지만 아직 아무도 안 가져감</li>
     *   <li>FAILED(LEASE_EXPIRED): "응답 없음"이었을 뿐 실패가 아니다</li>
     * </ul>
     * DONE이거나 워커가 보고한 FAILED는 덮어쓰지 않는다.
     */
    public boolean canAcceptResult(String reportedWorkerId, int reportedAttempt) {
        if (workerId == null || !workerId.equals(reportedWorkerId) || attempt != reportedAttempt) {
            return false;
        }
        return switch (status) {
            case RUNNING, PENDING -> true;
            case FAILED -> isLeaseExpired();
            case DONE, CANCELED -> false;
        };
    }

    /** 결과를 받아 끝낸다. 받을지는 canAcceptResult로 먼저 확인한다. */
    public void complete(String result, LocalDateTime now) {
        this.status = AiJobStatus.DONE;
        this.result = result;
        clearError();
        finish(now);
    }

    /** 워커가 보고한 실패로 끝낸다. 자동으로 다시 돌리지 않는다(매번 유료 호출) - 다시 시도는 어드민이 새 작업으로. */
    public void fail(String errorCode, String errorMessage, boolean retryable, LocalDateTime now) {
        this.status = AiJobStatus.FAILED;
        this.result = null;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.errorRetryable = retryable;
        finish(now);
    }

    /**
     * 관리자 취소. 취소할 수 있는지는 isInProgress로 먼저 확인한다.
     * 처리 중(RUNNING)이었다면 워커는 계속 처리하지만, 그 결과는 받지 않는다(canAcceptResult).
     * worker_id·attempt는 기록으로 남긴다.
     */
    public void cancel(Long adminId, LocalDateTime now) {
        this.status = AiJobStatus.CANCELED;
        this.canceledBy = adminId;
        finish(now);
    }

    /** 결과와 함께 온 분석 정보. 받은 결과에만 붙인다(거절한 보고의 정보는 남기지 않는다). */
    public void recordMeta(String meta) {
        this.meta = meta;
    }

    public boolean isLeaseOver(LocalDateTime now) {
        return status == AiJobStatus.RUNNING && leaseUntil != null && leaseUntil.isBefore(now);
    }

    /**
     * lease가 지난 RUNNING 작업 정리(워커가 꺼졌거나 잠자기·죽음).
     * 시도가 남았으면 PENDING으로 되돌려 다른 워커·재시작한 워커가 가져가게 하고, 아니면 FAILED(LEASE_EXPIRED).
     * 어느 쪽이든 worker_id·attempt는 남긴다 - 그 뒤에 도착한 직전 담당의 결과를 받기 위해.
     */
    public void expireLease(LocalDateTime now) {
        if (!isLeaseOver(now)) {
            return;
        }
        this.leaseUntil = null;
        if (attempt < MAX_ATTEMPTS) {
            this.status = AiJobStatus.PENDING;
            return;
        }
        fail(LEASE_EXPIRED, LEASE_EXPIRED_MESSAGE, true, now);
    }

    /** 관리자 처리 결과(피드백)를 받을지. AI 결과가 있는 작업만 - 결과를 어떻게 썼는지에 대한 기록이므로. */
    public boolean canReceiveFeedback() {
        return status == AiJobStatus.DONE;
    }

    public boolean isLeaseExpired() {
        return status == AiJobStatus.FAILED && LEASE_EXPIRED.equals(errorCode);
    }

    /**
     * 같은 대상에 새 작업을 만들지 말고 이 작업을 돌려줄지(버튼 연타로 같은 유료 호출이 여러 번 나가는 것 방지).
     * 관리자가 취소할 수 있는 작업도 이것뿐이다.
     */
    public boolean isInProgress() {
        return status == AiJobStatus.PENDING || status == AiJobStatus.RUNNING;
    }

    private void clearError() {
        this.errorCode = null;
        this.errorMessage = null;
        this.errorRetryable = null;
    }

    private void finish(LocalDateTime now) {
        this.leaseUntil = null;
        this.finishedAt = now;
    }
}