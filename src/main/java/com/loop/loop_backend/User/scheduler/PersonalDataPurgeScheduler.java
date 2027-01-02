package com.loop.loop_backend.User.scheduler;

import com.loop.loop_backend.Block.repository.BlockRepository;
import com.loop.loop_backend.CompanionHeart.repository.CompanionHeartRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Inquiry.repository.InquiryRepository;
import com.loop.loop_backend.Report.repository.ReportImageRepository;
import com.loop.loop_backend.Report.repository.ReportRepository;
import com.loop.loop_backend.Report.repository.SanctionRecordRepository;
import com.loop.loop_backend.User.domain.Status;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 개인정보 처리방침에 따른 개인정보 삭제 스케줄러.
 * <ul>
 *   <li>동행 프로필: 관람일 다음 날 10시 이후 삭제 (D+1)</li>
 *   <li>신고·제재·문의 기록: 1년 경과 후 삭제</li>
 *   <li>탈퇴 회원 차단 기록: PII 보관기간 종료 후 삭제</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PersonalDataPurgeScheduler {

    private final CompanionPostRepository companionPostRepository;
    private final CompanionHeartRepository companionHeartRepository;
    private final ReportRepository reportRepository;
    private final ReportImageRepository reportImageRepository;
    private final SanctionRecordRepository sanctionRecordRepository;
    private final InquiryRepository inquiryRepository;
    private final BlockRepository blockRepository;

    @Scheduled(cron = "0 10 10 * * *", zone = "Asia/Seoul") // 매일 10:10 (D+1 삭제 기준 10시 직후)
    @Transactional
    public void purge() {
        purgeExpiredCompanionPosts();
        purgeOldRecords();
        purgeWithdrawnBlocks();
    }

    /**
     * 관람일(고른 일정의 날짜) 다음 날 10시가 지난 동행 프로필을 삭제한다.
     */
    private void purgeExpiredCompanionPosts() {
        LocalDateTime now = LocalDateTime.now();
        // 관람일 <= 오늘인 글만 DB에서 후보로 가져오고(관람일이 오늘이면 아직 안 지났을 수 있다 - 10시 기준),
        // 정확한 만료는 isExpired로 가린다. 예전에는 관람일을 시작일 + DAY로 계산해 시작일로 후보를 넓게 잡았다.
        LocalDate today = now.toLocalDate();
        Specification<CompanionPost> spec = (root, query, cb) ->
                cb.lessThanOrEqualTo(root.get("schedule").get("date"), today);
        List<CompanionPost> candidates = companionPostRepository.findAll(spec);
        List<CompanionPost> expired = candidates.stream()
                .filter(cp -> cp.isExpired(now))
                .toList();
        if (expired.isEmpty()) return;

        companionHeartRepository.deleteAllByCompanionPostIn(expired);
        companionPostRepository.deleteAll(expired);
        log.info("만료 동행 프로필 삭제: {}건", expired.size());
    }

    /** 신고·신고 이미지·제재·문의를 1년 경과 기준으로 삭제한다. FK 순서: 제재→이미지→신고. */
    private void purgeOldRecords() {
        LocalDateTime oneYearAgo = LocalDateTime.now().minusYears(1);
        int sanctions = sanctionRecordRepository.deleteByProcessedAtBefore(oneYearAgo);
        // 아직 1년 안 된 제재가 1년 넘은 신고를 참조할 수 있으므로 FK 해제
        sanctionRecordRepository.unlinkOldReports(oneYearAgo);
        int images = reportImageRepository.deleteByReportCreatedAtBefore(oneYearAgo);
        int reports = reportRepository.deleteByCreatedAtBefore(oneYearAgo);
        int inquiries = inquiryRepository.deleteByCreatedAtBefore(oneYearAgo);

        int total = sanctions + reports + images + inquiries;
        if (total > 0) {
            log.info("1년 경과 기록 삭제 — 제재: {}건, 신고: {}건(이미지 {}건), 문의: {}건",
                    sanctions, reports, images, inquiries);
        }
    }

    /** PII 보관기간이 끝난 탈퇴 회원의 차단 기록을 삭제한다 (providerId가 null이면 보관기간 종료). */
    private void purgeWithdrawnBlocks() {
        int blocks = blockRepository.deletePurgedWithdrawnBlocks(Status.WITHDRAWN);
        if (blocks > 0) log.info("탈퇴 회원 차단 기록 삭제: {}건", blocks);
    }
}
