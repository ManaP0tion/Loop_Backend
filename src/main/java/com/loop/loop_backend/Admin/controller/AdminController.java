package com.loop.loop_backend.Admin.controller;

import com.loop.loop_backend.Admin.domain.AdminAccessLog;
import com.loop.loop_backend.Admin.repository.AdminAccessLogRepository;
import com.loop.loop_backend.Admin.service.AdminAccessLogService;
import com.loop.loop_backend.Artist.domain.Artist;
import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Artist.dto.ArtistProductDto;
import com.loop.loop_backend.Artist.dto.ArtistProductRequest;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.Artist.service.ArtistImageCopyService;
import com.loop.loop_backend.Artist.service.ArtistService;
import com.loop.loop_backend.Chat.domain.Message;
import com.loop.loop_backend.Chat.repository.ChatRoomRepository;
import com.loop.loop_backend.Chat.repository.MessageRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.ConcertImport.domain.ConcertImport;
import com.loop.loop_backend.ConcertImport.domain.ImportStatus;
import com.loop.loop_backend.ConcertImport.kopis.KopisSyncService;
import com.loop.loop_backend.ConcertImport.repository.ConcertImportRepository;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.ConcertImport.service.ConcertImportService;
import com.loop.loop_backend.Config.RedisConfig;
import com.loop.loop_backend.Inquiry.domain.Inquiry;
import com.loop.loop_backend.Inquiry.domain.InquiryStatus;
import com.loop.loop_backend.Inquiry.domain.InquiryType;
import com.loop.loop_backend.Inquiry.repository.InquiryRepository;
import com.loop.loop_backend.Mail.domain.MailLog;
import com.loop.loop_backend.Mail.domain.MailType;
import com.loop.loop_backend.Mail.repository.MailLogRepository;
import com.loop.loop_backend.Mail.service.MailService;
import com.loop.loop_backend.Report.domain.AppealStatus;
import com.loop.loop_backend.Report.domain.Report;
import com.loop.loop_backend.Report.domain.ReportAction;
import com.loop.loop_backend.Report.domain.ReportStatus;
import com.loop.loop_backend.Report.domain.SanctionRecord;
import com.loop.loop_backend.Report.repository.ReportRepository;
import com.loop.loop_backend.Report.repository.SanctionRecordRepository;
import com.loop.loop_backend.Storage.service.S3StorageService;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Role;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.User.service.UserService;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.CommonResponse;
import com.loop.loop_backend.common.exception.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.loop.loop_backend.common.util.WebUrls;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.io.input.BOMInputStream;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 관리자 콘솔 API. 모든 엔드포인트는 SecurityConfig 에서 hasRole(ADMIN) 로 잠겨 있음.
 * 개인정보(회원/신고/채팅) 접근은 AdminAccessLog 로 감사 기록을 남긴다.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Tag(name = "Admin", description = "관리자 콘솔 API (ADMIN 전용)")
public class AdminController {

    private final UserRepository userRepository;
    private final UserService userService;
    private final ReportRepository reportRepository;
    // 사용자가 "내 제재 이력"(GET /api/users/me/reports/sanctions)에서 조회할 수 있도록,
    // 정지 조치를 적용할 때마다(신고 처리든 아래 직접 정지든) 이곳에도 기록을 남긴다.
    private final SanctionRecordRepository sanctionRecordRepository;
    private final InquiryRepository inquiryRepository;
    private final ArtistRepository artistRepository;
    private final ArtistService artistService;
    private final ConcertRepository concertRepository;
    private final CompanionPostRepository companionPostRepository;
    private final MessageRepository messageRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final MailLogRepository mailLogRepository;
    private final MailService mailService;
    private final AdminAccessLogRepository accessLogRepository;
    private final AdminAccessLogService accessLog;
    private final S3StorageService s3StorageService;
    private final KopisSyncService kopisSyncService;
    private final ArtistImageCopyService artistImageCopyService;
    private final ConcertImportRepository concertImportRepository;
    private final ConcertImportService concertImportService;

    // ================= DASHBOARD =================

    /** 관리자 진입 시 한눈에 보는 요약. 처리 대기 큐(신고·이의제기) + 서비스 KPI. 모두 카운트 쿼리라 캐시 불필요. */
    @GetMapping("/dashboard")
    public ResponseEntity<CommonResponse<DashboardStats>> dashboard() {
        LocalDateTime weekAgo = LocalDateTime.now().minusDays(7);
        DashboardStats stats = new DashboardStats(
                reportRepository.countByStatusIn(List.of(ReportStatus.RECEIVED, ReportStatus.PROCESSING)),
                reportRepository.countByAppealStatus(AppealStatus.RAISED),
                userRepository.count(),
                userRepository.countByCreatedAtAfter(weekAgo),
                companionPostRepository.count(),
                companionPostRepository.countByCreatedAtAfter(weekAgo),
                inquiryRepository.countPending(),
                inquiryRepository.countByCreatedAtAfter(weekAgo),
                chatRoomRepository.count(),
                chatRoomRepository.countActiveRooms());
        return ResponseEntity.ok(CommonResponse.success(stats));
    }

    // ================= USERS =================

    @GetMapping("/users")
    public ResponseEntity<CommonResponse<PageResp<UserRow>>> listUsers(
            @RequestParam(required = false) Status status,
            @RequestParam(required = false) Role role,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Page<User> p = userRepository.searchForAdmin(status, role, q, PageRequest.of(page, size));
        return ResponseEntity.ok(CommonResponse.success(PageResp.from(p.map(UserRow::of))));
    }

    @GetMapping("/users/{id}")
    @Transactional
    public ResponseEntity<CommonResponse<UserRow>> getUser(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long id) {
        User u = userRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        accessLog.log(adminId, req, "VIEW_USER", "USER", id, "관리자 회원 개인정보 조회");
        return ResponseEntity.ok(CommonResponse.success(UserRow.of(u)));
    }

    /** 약관 제6조 3항: 고객센터 요청 시 성별/생년월일 수정. */
    @PatchMapping("/users/{id}")
    @Transactional
    public ResponseEntity<CommonResponse<UserRow>> updateUser(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @PathVariable Long id, @RequestBody UserPatch body) {
        User u = userRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        u.updateBirthAndGender(body.birthDate(), body.gender());
        accessLog.log(adminId, req, "UPDATE_USER", "USER", id,
                "birthDate/gender 수정 요청: " + body);
        return ResponseEntity.ok(CommonResponse.success(UserRow.of(u)));
    }

    @PostMapping("/users/{id}/suspend")
    @Transactional
    public ResponseEntity<CommonResponse<UserRow>> suspend(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @PathVariable Long id, @RequestBody SuspendReq body) {
        User u = userRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        Integer days = body.days();
        LocalDateTime until = (days == null) ? null : LocalDateTime.now().plusDays(days);
        // 신고 없이 관리자가 직접 정지시키는 경로라 report는 null로 남긴다 (applySuspension 참고)
        applySuspension(u, until, body.reason(), null);
        accessLog.log(adminId, req, "SUSPEND_USER", "USER", id,
                "정지 " + (days == null ? "영구" : days + "일") + " · 사유: " + body.reason());
        return ResponseEntity.ok(CommonResponse.success(UserRow.of(u)));
    }

    // 정지 처리(User 상태 변경)와 "내 제재 이력" 기록(SanctionRecord)을 한 번에 처리하는 헬퍼.
    // report가 null이면 신고를 거치지 않고 관리자가 직접 정지시킨 경우, non-null이면 그 신고 처리로 인한 정지.
    private void applySuspension(User target, LocalDateTime until, String adminNote, Report report) {
        target.suspend(until);
        sanctionRecordRepository.save(SanctionRecord.builder()
                .targetUser(target)
                .suspendedUntil(until)
                .adminNote(adminNote)
                .report(report)
                .build());
    }

    @PostMapping("/users/{id}/lift")
    @Transactional
    public ResponseEntity<CommonResponse<UserRow>> lift(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long id) {
        User u = userRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        u.liftSuspension();
        accessLog.log(adminId, req, "LIFT_USER", "USER", id, "정지 해제");
        return ResponseEntity.ok(CommonResponse.success(UserRow.of(u)));
    }

    @PostMapping("/users/{id}/terminate")
    @Transactional
    public ResponseEntity<CommonResponse<UserRow>> terminate(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long id) {
        // 해지도 탈퇴와 같은 규칙으로 개인정보를 지운다(개인정보 보관기간 포함 - UserServiceImpl.withdrawUser)
        userService.withdrawUser(id);
        User u = userRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        accessLog.log(adminId, req, "TERMINATE_USER", "USER", id, "계정 해지");
        return ResponseEntity.ok(CommonResponse.success(UserRow.of(u)));
    }

    // ================= REPORTS =================

    @GetMapping("/reports")
    @Transactional(readOnly = true)
    public ResponseEntity<CommonResponse<PageResp<ReportRow>>> listReports(
            @RequestParam(required = false) ReportStatus status,
            @RequestParam(required = false) AppealStatus appeal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Page<Report> p = reportRepository.searchForAdmin(status, appeal, PageRequest.of(page, size));
        return ResponseEntity.ok(CommonResponse.success(PageResp.from(p.map(ReportRow::of))));
    }

    @GetMapping("/reports/{id}")
    @Transactional
    public ResponseEntity<CommonResponse<ReportRow>> getReport(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long id) {
        Report r = reportRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
        List<String> imageUrls = r.getImages().stream()
                .map(img -> s3StorageService.generatePresignedGetUrl(img.getImageUrl(), java.time.Duration.ofMinutes(15)))
                .toList();
        accessLog.log(adminId, req, "VIEW_REPORT", "REPORT", id, "신고 상세 조회");
        return ResponseEntity.ok(CommonResponse.success(ReportRow.of(r, imageUrls)));
    }

    @PatchMapping("/reports/{id}/status")
    @Transactional
    public ResponseEntity<CommonResponse<ReportRow>> updateReportStatus(
            @PathVariable Long id, @RequestBody Map<String, String> body) {
        Report r = reportRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
        r.updateStatus(ReportStatus.valueOf(body.get("status")));
        return ResponseEntity.ok(CommonResponse.success(ReportRow.of(r)));
    }

    @PostMapping("/reports/{id}/action")
    @Transactional
    public ResponseEntity<CommonResponse<ReportRow>> applyAction(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @PathVariable Long id, @RequestBody ActionReq body) {
        Report r = reportRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
        r.applyAction(body.action(), body.note());

        // 피신고자에 실제 조치 반영 (정지된 경우 SanctionRecord에도 기록 - applySuspension 참고)
        User target = r.getTargetUser();
        switch (body.action()) {
            case SUSPEND_30D -> applySuspension(target, LocalDateTime.now().plusDays(30), body.note(), r);
            case SUSPEND_1Y -> applySuspension(target, LocalDateTime.now().plusDays(365), body.note(), r);
            case PERMANENT -> applySuspension(target, null, body.note(), r);
            case NONE -> { /* no user side effect */ }
        }
        accessLog.log(adminId, req, "REPORT_ACTION", "REPORT", id,
                "조치 " + body.action() + " · 대상 userId=" + target.getId());
        return ResponseEntity.ok(CommonResponse.success(ReportRow.of(r)));
    }

    @PostMapping("/reports/{id}/close")
    @Transactional
    public ResponseEntity<CommonResponse<ReportRow>> closeReport(
            @PathVariable Long id, @RequestBody Map<String, String> body) {
        Report r = reportRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
        r.closeWithoutAction(body.getOrDefault("note", ""));
        return ResponseEntity.ok(CommonResponse.success(ReportRow.of(r)));
    }

    /** 신고 건에 대한 채팅 열람 (약관 제11조 5·8항 · 처리방침 조치 시 회원 고지 근거). */
    @GetMapping("/reports/{id}/chat")
    @Transactional
    public ResponseEntity<CommonResponse<List<MessageRow>>> viewReportChat(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long id) {
        Report r = reportRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
        Long roomId = r.getChatRoomId();
        if (roomId == null) {
            accessLog.log(adminId, req, "VIEW_REPORT_CHAT", "REPORT", id, "채팅 없음");
            return ResponseEntity.ok(CommonResponse.success(List.of()));
        }
        var msgs = messageRepository
                .findByChatRoom_IdOrderByCreatedAtDesc(roomId, PageRequest.of(0, 200))
                .stream().map(MessageRow::of).toList();
        accessLog.log(adminId, req, "VIEW_REPORT_CHAT", "CHAT_ROOM", roomId,
                "신고 #" + id + " 관련 채팅 열람 (건수: " + msgs.size() + ")");
        return ResponseEntity.ok(CommonResponse.success(msgs));
    }

    @PostMapping("/reports/{id}/appeal/raise")
    @Transactional
    public ResponseEntity<CommonResponse<ReportRow>> raiseAppeal(@PathVariable Long id) {
        Report r = reportRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
        r.raiseAppeal();
        return ResponseEntity.ok(CommonResponse.success(ReportRow.of(r)));
    }

    @PostMapping("/reports/{id}/appeal/resolve")
    @Transactional
    public ResponseEntity<CommonResponse<ReportRow>> resolveAppeal(
            @PathVariable Long id, @RequestBody AppealReq body) {
        Report r = reportRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
        AppealStatus resolution = body.resolution();
        if (resolution != AppealStatus.UPHELD && resolution != AppealStatus.OVERTURNED) {
            throw new BusinessException(ErrorCode.APPEAL_INVALID_STATE);
        }
        r.resolveAppeal(resolution, body.note());
        // 조치해제 시 대상 정지 해제
        if (resolution == AppealStatus.OVERTURNED) {
            r.getTargetUser().liftSuspension();
        }
        return ResponseEntity.ok(CommonResponse.success(ReportRow.of(r)));
    }

    // ================= INQUIRIES =================

    @GetMapping("/inquiries")
    @Transactional(readOnly = true)
    public ResponseEntity<CommonResponse<PageResp<InquiryRow>>> listInquiries(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        Page<Inquiry> p = inquiryRepository.findAll(PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")));
        return ResponseEntity.ok(CommonResponse.success(PageResp.from(p.map(InquiryRow::of))));
    }

    @GetMapping("/inquiries/{id}")
    @Transactional
    public ResponseEntity<CommonResponse<InquiryRow>> getInquiry(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long id) {
        Inquiry i = inquiryRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.INQUIRY_NOT_FOUND));
        accessLog.log(adminId, req, "VIEW_INQUIRY", "INQUIRY", id, "고객센터 문의 조회");
        return ResponseEntity.ok(CommonResponse.success(InquiryRow.of(i)));
    }

    @PatchMapping("/inquiries/{id}/status")
    @Transactional
    public ResponseEntity<CommonResponse<InquiryRow>> updateInquiryStatus(
            @PathVariable Long id, @RequestBody InquiryStatusReq body) {
        Inquiry i = inquiryRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.INQUIRY_NOT_FOUND));
        i.updateStatus(body.status());
        return ResponseEntity.ok(CommonResponse.success(InquiryRow.of(i)));
    }

    // ================= ARTISTS (Concert 있는 삭제도 cascade — 도메인 FK가 처리) =================

    @GetMapping("/artists")
    public ResponseEntity<CommonResponse<List<ArtistRow>>> listArtists() {
        return ResponseEntity.ok(CommonResponse.success(
                artistRepository.findAll().stream().map(ArtistRow::of).toList()));
    }

    @PostMapping("/artists")
    @Transactional
    public ResponseEntity<CommonResponse<ArtistRow>> createArtist(@RequestBody ArtistReq body) {
        Artist a = artistRepository.save(Artist.builder()
                .name(body.name())
                .baseName(body.baseName())
                .nameKo(body.nameKo())
                .nameAlias(body.nameAlias())
                .imageUrl(body.imageUrl())
                .nationality(body.nationality())
                .autoFetchConcerts(false)
                .build());
        a.changeLinks(body.instagramUrl(), body.xUrl(), body.homepageUrl());
        return ResponseEntity.ok(CommonResponse.success(ArtistRow.of(a)));
    }

    @PutMapping("/artists/{id}")
    @Transactional
    public ResponseEntity<CommonResponse<ArtistRow>> updateArtist(@PathVariable Long id, @RequestBody ArtistReq body) {
        Artist a = artistRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
        a.update(body.name(), body.baseName(), body.nameKo(), body.nameAlias(), body.imageUrl(), body.nationality());
        a.changeLinks(body.instagramUrl(), body.xUrl(), body.homepageUrl());
        return ResponseEntity.ok(CommonResponse.success(ArtistRow.of(a)));
    }

    @PatchMapping("/artists/{id}/auto-fetch")
    @Transactional
    public ResponseEntity<CommonResponse<ArtistRow>> toggleAutoFetch(
            @PathVariable Long id, @RequestBody AutoFetchReq body) {
        Artist a = artistRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
        a.updateAutoFetch(body.autoFetchConcerts());
        return ResponseEntity.ok(CommonResponse.success(ArtistRow.of(a)));
    }

    public record AutoFetchReq(boolean autoFetchConcerts) {}

    // 관련 상품은 아티스트 수정(PUT)과 분리 - PUT은 통째로 교체라 상품 없이 보내면 상품이 지워지고, 목록 API에 붙이면 아티스트 수만큼 쿼리가 늘어난다.
    @GetMapping("/artists/{id}/products")
    @Operation(summary = "아티스트 관련 상품 조회", description = "입력한 순서대로. 이 아티스트의 공연 상세에 같은 목록이 나간다")
    @Transactional(readOnly = true)
    public ResponseEntity<CommonResponse<List<ArtistProductDto>>> getArtistProducts(@PathVariable Long id) {
        Artist a = artistRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
        return ResponseEntity.ok(CommonResponse.success(ArtistProductDto.listOf(a)));
    }

    @PostMapping("/artists/{id}/products")
    @Operation(summary = "아티스트 관련 상품 추가(HTML)",
            description = "CDJapan 어필리에이트 HTML 전문을 보내면 링크·이미지·상품명을 꺼내 **맨 뒤에** 추가한다. 응답은 전체 목록.\n\n" +
                    "HTML에 링크·이미지가 없거나, 링크·이미지가 http/https 주소가 아니면 400")
    @Transactional
    public ResponseEntity<CommonResponse<List<ArtistProductDto>>> addArtistProduct(
            @PathVariable Long id, @RequestBody ArtistProductRequest body) {
        Artist a = artistRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
        a.addProduct(body.toDomain());
        return ResponseEntity.ok(CommonResponse.success(ArtistProductDto.listOf(a)));
    }

    @PutMapping("/artists/{id}/products")
    @Operation(summary = "아티스트 관련 상품 목록 저장(수정·삭제·순서 변경)",
            description = "조회로 받은 목록을 고쳐 통째로 보낸다 - 보낸 목록으로 교체하고 보낸 순서대로 노출한다. 빠진 상품은 삭제, []는 모두 비움.\n\n" +
                    "상품마다 `{ title, linkUrl, imageUrl }`. 링크·이미지는 필수(http/https만), 상품명은 선택. " +
                    "새 상품 추가는 POST(HTML)로 한다.\n\n" +
                    "하나라도 잘못되면 400이고 아무것도 바뀌지 않는다")
    @Transactional
    public ResponseEntity<CommonResponse<List<ArtistProductDto>>> replaceArtistProducts(
            @PathVariable Long id, @RequestBody List<ArtistProductDto> body) {
        Artist a = artistRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
        a.replaceProducts(ArtistProductDto.toDomain(body));
        return ResponseEntity.ok(CommonResponse.success(ArtistProductDto.listOf(a)));
    }

    @DeleteMapping("/artists/{id}")
    @Transactional
    public ResponseEntity<CommonResponse<Void>> deleteArtist(@PathVariable Long id) {
        // 곡 선삭제 등 삭제 규칙은 서비스 한 곳에서 관리한다
        artistService.deleteArtist(id);
        return ResponseEntity.ok(CommonResponse.success(null));
    }

    // S3 공개 버킷 업로드 후 아티스트의 imageUrl 갱신. 프론트는 JSON 저장 뒤 별도로 호출.
    @PostMapping(value = "/artists/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public ResponseEntity<CommonResponse<Map<String, String>>> uploadArtistImage(
            @PathVariable Long id, @RequestPart("image") MultipartFile image) {
        Artist a = artistRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
        String url = s3StorageService.uploadPublic("artists", id, image);
        a.update(a.getName(), a.getBaseName(), a.getNameKo(), a.getNameAlias(), url, a.getNationality());
        return ResponseEntity.ok(CommonResponse.success(Map.of("imageUrl", url)));
    }

    // 외부 imageUrl(CSV·수기 입력)을 S3로 복사. 몇 분 걸릴 수 있어 백그라운드로 시작만 하고 바로 응답한다.
    @PostMapping("/artists/images/copy-to-s3")
    @Operation(summary = "아티스트 외부 이미지 S3로 옮기기",
            description = "S3가 아닌 imageUrl을 내려받아 S3에 올리고 주소를 교체. 실행 중이면 409. 결과는 GET 같은 경로로 확인")
    public ResponseEntity<CommonResponse<String>> copyArtistImagesToS3(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req) {
        if (artistImageCopyService.isRunning()) {
            throw new BusinessException(ErrorCode.IMAGE_COPY_ALREADY_RUNNING);
        }
        artistImageCopyService.copyAllAsync();
        accessLog.log(adminId, req, "COPY_ARTIST_IMAGES", "ARTIST", null, "아티스트 외부 이미지 S3 복사 시작");
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(CommonResponse.success("이미지 복사를 시작했습니다."));
    }

    @GetMapping("/artists/images/copy-to-s3")
    @Operation(summary = "아티스트 이미지 S3 복사 상태", description = "running=true면 진행 중. result는 마지막 실행 결과(서버 재시작 시 사라짐, 없으면 null)")
    public ResponseEntity<CommonResponse<Map<String, Object>>> artistImageCopyStatus() {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("running", artistImageCopyService.isRunning());
        body.put("result", artistImageCopyService.getLastResult());
        return ResponseEntity.ok(CommonResponse.success(body));
    }

    // 수정 폼의 전체 항목. 업로드와 같은 헤더라 받은 파일을 고쳐 그대로 다시 올리면 된다. UTF-8 BOM(엑셀 한글 깨짐 방지).
    @GetMapping("/artists/links/csv")
    @Operation(summary = "아티스트 CSV 다운로드",
            description = "헤더: id, name, baseName, nameKo, nameAlias, imageUrl, nationality, instagramUrl, xUrl, homepageUrl")
    public ResponseEntity<byte[]> exportArtistLinksCsv() throws IOException {
        StringWriter out = new StringWriter();
        out.write('\uFEFF');
        try (CSVPrinter printer = new CSVPrinter(out, CSVFormat.DEFAULT.builder().setHeader(ARTIST_CSV_HEADER).build())) {
            for (Artist a : artistRepository.findAll(Sort.by("id"))) {
                printer.printRecord(a.getId(), a.getName(), a.getBaseName(), a.getNameKo(), a.getNameAlias(),
                        a.getImageUrl(), a.getNationality(), a.getInstagramUrl(), a.getXUrl(), a.getHomepageUrl());
            }
        }
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"artists.csv\"")
                .body(out.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static final String[] ARTIST_CSV_HEADER = {"id", "name", "baseName", "nameKo", "nameAlias",
            "imageUrl", "nationality", "instagramUrl", "xUrl", "homepageUrl"};

    // 아티스트 일괄 등록·수정. id(없으면 name)로 매칭, 빈 칸은 기존 값 유지(CSV로 값을 지우지는 못함). 없는 열도 유지.
    // name은 id로 매칭한 행에서만 바뀐다. id 없이 name으로 못 찾으면 새로 등록한다(페스티벌 라인업 아티스트 일괄 추가용).
    // 없는 id·같은 이름이 여럿인 name·잘못된 값(링크 URL·국적·길이) 행은 건너뛰고 행 번호로 알려준다.
    @PostMapping(value = "/artists/links/csv", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "아티스트 CSV 업로드",
            description = "UTF-8(BOM 허용). 헤더: id, name, baseName, nameKo, nameAlias, imageUrl, nationality(JP/KR/OVERSEAS), instagramUrl, xUrl, homepageUrl. "
                    + "id가 비면 name으로 매칭하고, 없는 name이면 새 아티스트로 등록(자동 수집 꺼짐). 빈 칸은 기존 값 유지. "
                    + "같은 이름 아티스트가 DB에 여럿이면 그 행은 실패(id로 지정). 링크는 http/https만, imageUrl은 500자까지")
    @Transactional
    public ResponseEntity<CommonResponse<ArtistLinkCsvResult>> importArtistLinksCsv(
            @RequestPart("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) throw new BusinessException(ErrorCode.EMPTY_FILE);
        int created = 0, updated = 0, unchanged = 0;
        List<Long> failedRows = new ArrayList<>();
        // 같은 파일에 같은 이름이 또 나오면 방금 만든 아티스트를 수정한다(중복 생성 방지)
        Map<String, Artist> createdByName = new java.util.HashMap<>();
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader().setSkipHeaderRecord(true).setTrim(true).setIgnoreEmptyLines(true).build();
        try (Reader reader = new InputStreamReader(
                BOMInputStream.builder().setInputStream(file.getInputStream()).get(), StandardCharsets.UTF_8)) {
            for (CSVRecord r : format.parse(reader)) {
                String id = csvColumn(r, "id"), name = csvColumn(r, "name");
                CsvMatch match = findArtistForCsv(id, name, createdByName);
                if (match.failed()) {
                    failedRows.add(r.getRecordNumber());
                    continue;
                }
                Artist a = match.artist(); // null이면 새로 등록
                try {
                    // 먼저 전부 검증해 한 칸만 잘못돼도 행 전체를 건너뛴다(일부만 반영되지 않게)
                    String nName = a == null || !id.isEmpty() ? csvText(name, current(a, Artist::getName), 100) : a.getName();
                    String nBase = csvText(csvColumn(r, "baseName"), current(a, Artist::getBaseName), 100);
                    String nKo = csvText(csvColumn(r, "nameKo"), current(a, Artist::getNameKo), 200);
                    String nAlias = csvText(csvColumn(r, "nameAlias"), current(a, Artist::getNameAlias), 200);
                    // 이미지는 링크와 달리 눌러서 열리지 않아 스킴은 보지 않는다(어드민 단건 등록과 같음). 컬럼 길이만 지킨다
                    String nImage = csvText(csvColumn(r, "imageUrl"), current(a, Artist::getImageUrl), 500);
                    String nat = csvColumn(r, "nationality");
                    Nationality nNat = nat.isEmpty() ? current(a, Artist::getNationality) : Nationality.valueOf(nat);
                    String nIg = csvUrl(csvColumn(r, "instagramUrl"), current(a, Artist::getInstagramUrl));
                    String nX = csvUrl(csvColumn(r, "xUrl"), current(a, Artist::getXUrl));
                    String nHome = csvUrl(csvColumn(r, "homepageUrl"), current(a, Artist::getHomepageUrl));
                    if (a == null) {
                        // 어드민 단일 등록·라인업 직접 입력과 같이 KOPIS 자동 수집은 끈 채로 만든다
                        Artist newArtist = Artist.builder()
                                .name(nName).baseName(nBase).nameKo(nKo).nameAlias(nAlias)
                                .imageUrl(nImage).nationality(nNat).autoFetchConcerts(false)
                                .build();
                        newArtist.changeLinks(nIg, nX, nHome);
                        artistRepository.save(newArtist);
                        createdByName.put(nName, newArtist);
                        created++;
                        continue;
                    }
                    List<Object> before = Arrays.asList(a.getName(), a.getBaseName(), a.getNameKo(), a.getNameAlias(),
                            a.getImageUrl(), a.getNationality(), a.getInstagramUrl(), a.getXUrl(), a.getHomepageUrl());
                    if (before.equals(Arrays.asList(nName, nBase, nKo, nAlias, nImage, nNat, nIg, nX, nHome))) {
                        unchanged++;
                    } else {
                        a.update(nName, nBase, nKo, nAlias, nImage, nNat);
                        a.changeLinks(nIg, nX, nHome);
                        updated++;
                    }
                } catch (IllegalArgumentException e) {
                    failedRows.add(r.getRecordNumber());
                }
            }
        } catch (IllegalArgumentException | IllegalStateException | UncheckedIOException e) {
            // 깨진 CSV(따옴표 짝 안 맞음, 헤더 중복 등)
            throw new BusinessException(ErrorCode.INVALID_REQUEST_FORMAT);
        }
        return ResponseEntity.ok(CommonResponse.success(new ArtistLinkCsvResult(created, updated, unchanged, failedRows)));
    }

    // 새로 만들 때는 기존 값이 없다
    private static <T> T current(Artist a, java.util.function.Function<Artist, T> getter) {
        return a == null ? null : getter.apply(a);
    }

    // 빈 칸이면 기존 값. 컬럼 길이를 넘으면 DB 오류(업로드 전체 롤백) 대신 그 행만 실패
    private static String csvText(String value, String current, int maxLength) {
        if (value.isEmpty()) return current;
        if (value.length() > maxLength) throw new IllegalArgumentException("too long");
        return value;
    }

    private static String csvUrl(String value, String current) {
        return value.isEmpty() ? current : WebUrls.normalize(value);
    }

    // CSV 행의 매칭 결과. 실패가 아니면서 artist가 null이면 새로 등록
    private record CsvMatch(Artist artist, boolean failed) {
        static final CsvMatch FAIL = new CsvMatch(null, true);
        static final CsvMatch CREATE = new CsvMatch(null, false);

        CsvMatch(Artist artist) {
            this(artist, false);
        }
    }

    private CsvMatch findArtistForCsv(String id, String name, Map<String, Artist> createdByName) {
        if (!id.isEmpty()) {
            try {
                return artistRepository.findById(Long.valueOf(id)).map(CsvMatch::new).orElse(CsvMatch.FAIL);
            } catch (NumberFormatException e) {
                return CsvMatch.FAIL;
            }
        }
        if (name.isEmpty()) return CsvMatch.FAIL;
        if (createdByName.containsKey(name)) return new CsvMatch(createdByName.get(name));
        List<Artist> found = artistRepository.findAllByName(name);
        if (found.isEmpty()) return CsvMatch.CREATE;
        // 같은 이름이 여럿이면 어느 아티스트인지 알 수 없다 - id로 지정해야 한다
        return found.size() == 1 ? new CsvMatch(found.get(0)) : CsvMatch.FAIL;
    }

    private static String csvColumn(CSVRecord r, String name) {
        return r.isMapped(name) && r.isSet(name) ? r.get(name) : "";
    }

    // ================= CONCERTS =================

    // 공연 목록·등록(POST)·수정(PATCH)·상세는 AdminConcertController로 옮겼다.

    // S3 공개 버킷 업로드 후 콘서트의 posterUrl 갱신. 프론트는 JSON 저장 뒤 별도로 호출.
    @PostMapping(value = "/concerts/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public ResponseEntity<CommonResponse<Map<String, String>>> uploadConcertPoster(
            @PathVariable Long id, @RequestPart("image") MultipartFile image) {
        Concert c = concertRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.CONCERT_NOT_FOUND));
        String url = s3StorageService.uploadPublic("concerts", id, image);
        c.updatePosterUrl(url);
        return ResponseEntity.ok(CommonResponse.success(Map.of("posterUrl", url)));
    }

    @DeleteMapping("/concerts/{id}")
    @Transactional
    @CacheEvict(cacheNames = RedisConfig.CONCERT_LIST_CACHE, allEntries = true)
    public ResponseEntity<CommonResponse<Void>> deleteConcert(@PathVariable Long id) {
        if (!concertRepository.existsById(id)) throw new BusinessException(ErrorCode.CONCERT_NOT_FOUND);
        // CompanionPost.concert ON DELETE CASCADE → 동행 프로필 함께 삭제. 채팅방은 ChatRoom.post SET_NULL 로 보존.
        // ChatRoom.concertId는 post와 별개로 저장된 스냅샷이라 DB 캐스케이드가 안 닿으므로, 여기서 직접 정리해서
        // 삭제된 공연 id를 계속 들고 있는 유령 참조가 안 남게 한다.
        chatRoomRepository.clearConcertId(id);
        concertImportService.markDeletedByConcert(id);
        concertRepository.deleteById(id);
        return ResponseEntity.ok(CommonResponse.success(null));
    }

    @PostMapping("/concerts/sync")
    public ResponseEntity<CommonResponse<String>> syncKopis(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req) {
        // 싱크가 몇 분 걸려 프록시 타임아웃이 나므로, 백그라운드로 시작만 하고 바로 응답한다.
        // 이미 돌고 있으면 새로 시작하지 않고 409로 알린다.
        if (kopisSyncService.isRunning()) {
            throw new BusinessException(ErrorCode.KOPIS_SYNC_ALREADY_RUNNING);
        }
        kopisSyncService.syncAllAsync();
        accessLog.log(adminId, req, "SYNC_KOPIS", "CONCERT", null, "KOPIS 공연 정보 수동 동기화 시작");
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(CommonResponse.success(
                "KOPIS 동기화를 시작했습니다. 끝나면 검토 대기 목록에 적재되며, 진행 상황은 서버 로그에서 확인하세요."));
    }

    // ================= CONCERT IMPORTS (KOPIS 수집 → 검토 대기) =================

    /** 검토 큐. status 미지정 시 전체. 기본 PENDING만 보고 싶으면 ?status=PENDING. */
    @GetMapping("/concert-imports")
    @Transactional(readOnly = true)
    public ResponseEntity<CommonResponse<PageResp<ImportRow>>> listImports(
            @RequestParam(required = false) ImportStatus status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
        Page<ConcertImport> p = (status == null)
                ? concertImportRepository.findAll(pageable)
                : concertImportRepository.findByStatus(status, pageable);
        return ResponseEntity.ok(CommonResponse.success(PageResp.from(p.map(ImportRow::of))));
    }

    /** 승인 → KOPIS 기본값으로 비공개 공연 생성. 관리자는 이후 공연 수정 API로 고치고 공개한다. */
    @PostMapping("/concert-imports/{id}/approve")
    @Transactional
    @Operation(summary = "검토 대기 공연 승인",
            description = "검토 큐(concert_imports)의 공연을 승인해 공연(concerts)을 **비공개로** 새로 만든다. 요청 본문은 없다.\n\n" +
                    "**KOPIS 값을 기본값으로 채운다** (관리자는 이후 PATCH /api/admin/concerts/{concertId}로 고치고 공개한다):\n" +
                    "- 공연명, 포스터, 기간, 유형\n" +
                    "- 공연장: KOPIS 시설·홀로 공연장 관리의 공연장을 연결하거나 새로 만든다(venueId)\n" +
                    "- 일반예매 1건: KOPIS 예매처 전부(놀유니버스 → NOL, 나머지는 이름 그대로). 예매 일시는 KOPIS에 없어 비어 있다\n" +
                    "- DAY별 공연 시각: KOPIS 공연 시간 안내(예: 토요일(17:00), 일요일(16:00))를 날짜의 요일에 맞춰 채운다. " +
                    "여러 회차이거나 못 읽으면 그 DAY는 비운다\n\n" +
                    "**경로의 id는 검토 큐 id**(GET /api/admin/concert-imports 목록의 id)이고, " +
                    "**응답의 concertId는 새로 만들어진 공연 id**라 서로 다른 값이다.")
    public ResponseEntity<CommonResponse<ImportApproveResp>> approveImport(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @Parameter(description = "검토 큐 id (GET /api/admin/concert-imports 목록의 id)") @PathVariable Long id) {
        Concert c = concertImportService.approve(id);
        accessLog.log(adminId, req, "APPROVE_IMPORT", "CONCERT", c.getId(),
                "수집 공연 #" + id + " 승인 → 콘서트 #" + c.getId() + " 생성");
        return ResponseEntity.ok(CommonResponse.success(ImportApproveResp.of(id, c)));
    }

    @PostMapping("/concert-imports/{id}/reject")
    @Transactional
    public ResponseEntity<CommonResponse<Void>> rejectImport(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        String reason = body != null ? body.getOrDefault("reason", "") : "";
        concertImportService.reject(id, reason);
        accessLog.log(adminId, req, "REJECT_IMPORT", "CONCERT", id, "수집 공연 거절 · 사유: " + reason);
        return ResponseEntity.ok(CommonResponse.success(null));
    }

    @PostMapping("/concert-imports/{id}/restore")
    @Transactional
    @Operation(summary = "삭제된 공연 복원",
            description = "삭제된 공연의 검토 큐 행(GET /api/admin/concert-imports?status=DELETED)을 검토 대기로 되돌린다. 요청 본문은 없다.\n\n" +
                    "다시 승인하면 **새 공연 id**로 만들어진다. 관리자가 고친 공연 정보, 동행 프로필, 셋리스트·투표는 돌아오지 않는다.\n\n" +
                    "- 삭제 상태가 아니면 409\n" +
                    "- 같은 KOPIS 공연으로 만든 공연이 이미 있으면 409")
    public ResponseEntity<CommonResponse<Void>> restoreImport(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @Parameter(description = "검토 큐 id") @PathVariable Long id) {
        concertImportService.restore(id);
        accessLog.log(adminId, req, "RESTORE_IMPORT", "CONCERT", id, "삭제된 수집 공연 복원");
        return ResponseEntity.ok(CommonResponse.success(null));
    }

    // ================= COMPANION POSTS =================

    @GetMapping("/companion-posts")
    @Transactional(readOnly = true)
    public ResponseEntity<CommonResponse<PageResp<CompanionRow>>> listPosts(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        Page<CompanionPost> p = companionPostRepository.findAll(
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")));
        return ResponseEntity.ok(CommonResponse.success(PageResp.from(p.map(CompanionRow::of))));
    }

    @DeleteMapping("/companion-posts/{id}")
    @Transactional
    public ResponseEntity<CommonResponse<Void>> deletePost(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long id) {
        if (!companionPostRepository.existsById(id))
            throw new BusinessException(ErrorCode.COMPANION_POST_NOT_FOUND);
        companionPostRepository.deleteById(id);
        accessLog.log(adminId, req, "DELETE_POST", "COMPANION_POST", id, "약관 위반 삭제 (약관 제13조 3항)");
        return ResponseEntity.ok(CommonResponse.success(null));
    }

    // ================= ACCESS LOGS =================

    @GetMapping("/access-logs")
    public ResponseEntity<CommonResponse<PageResp<AccessLogRow>>> listAccessLogs(
            @RequestParam(required = false) Long adminId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<AdminAccessLog> p = accessLogRepository.search(
                adminId, action,
                from != null ? from.atStartOfDay() : null,
                to != null ? to.plusDays(1).atStartOfDay() : null,
                pageable);
        return ResponseEntity.ok(CommonResponse.success(PageResp.from(p.map(AccessLogRow::of))));
    }

    // ================= MAIL LOGS =================

    @GetMapping("/mail-logs")
    public ResponseEntity<CommonResponse<PageResp<MailLogRow>>> listMailLogs(
            @RequestParam(required = false) MailType type,
            @RequestParam(required = false) Boolean success,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<MailLog> p = mailLogRepository.searchForAdmin(type, success, pageable);
        return ResponseEntity.ok(CommonResponse.success(PageResp.from(p.map(MailLogRow::of))));
    }

    /** 테스트용: 선택한 타입의 샘플 메일을 입력한 주소로 발송. 발송 결과는 mail-logs 에 그대로 남는다. */
    @PostMapping("/mail-logs/test")
    public ResponseEntity<CommonResponse<Void>> sendTestMail(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @RequestBody TestMailReq body) {
        if (body == null || body.type() == null || body.email() == null || body.email().isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        mailService.sendTest(body.type(), body.email().trim());
        accessLog.log(adminId, req, "SEND_TEST_MAIL", "MAIL", null, body.type() + " → " + body.email().trim());
        return ResponseEntity.ok(CommonResponse.success(null));
    }

    public record TestMailReq(MailType type, String email) {}

    // ================= ADMIN ACCOUNTS =================

    @GetMapping("/admins")
    public ResponseEntity<CommonResponse<List<UserRow>>> listAdmins() {
        return ResponseEntity.ok(CommonResponse.success(
                userRepository.findByRole(Role.ADMIN).stream().map(UserRow::of).toList()));
    }

    @PostMapping("/admins/{userId}/grant")
    @Transactional
    public ResponseEntity<CommonResponse<UserRow>> grantAdmin(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long userId) {
        User u = userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        u.changeRole(Role.ADMIN);
        accessLog.log(adminId, req, "GRANT_ADMIN", "USER", userId, "관리자 권한 부여");
        return ResponseEntity.ok(CommonResponse.success(UserRow.of(u)));
    }

    @PostMapping("/admins/{userId}/revoke")
    @Transactional
    public ResponseEntity<CommonResponse<UserRow>> revokeAdmin(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req, @PathVariable Long userId) {
        User u = userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        u.changeRole(Role.USER);
        accessLog.log(adminId, req, "REVOKE_ADMIN", "USER", userId, "관리자 권한 해제");
        return ResponseEntity.ok(CommonResponse.success(UserRow.of(u)));
    }

    // ================= DTOs (records) =================

    /** ① 처리 대기 큐(pendingReports·pendingAppeals) + ② 서비스 KPI */
    public record DashboardStats(
            long pendingReports, long pendingAppeals,
            long totalUsers, long newUsersThisWeek,
            long totalPosts, long newPostsThisWeek,
            long totalInquiries, long newInquiriesThisWeek,
            long totalChatRooms, long activeChatRooms) {}

    public record PageResp<T>(List<T> items, int page, int size, long totalElements, int totalPages) {
        static <T> PageResp<T> from(Page<T> p) {
            return new PageResp<>(p.getContent(), p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages());
        }
    }

    public record UserRow(Long id, String nickname, String email, String userId, Gender gender, LocalDate birthDate,
                          Status status, Role role, LocalDateTime suspendedUntil, LocalDateTime createdAt) {
        static UserRow of(User u) {
            return new UserRow(u.getId(), u.getNickname(), u.getEmail(), u.getUserId(),
                    u.getGender(), u.getBirthDate(), u.getStatus(), u.getRole(),
                    u.getSuspendedUntil(), u.getCreatedAt());
        }
    }

    public record UserPatch(LocalDate birthDate, Gender gender) {}
    public record SuspendReq(Integer days, String reason) {} // days=null → 영구

    public record ReportRow(Long id, Long reporterId, String reporterNickname,
                            Long targetId, String targetNickname,
                            String reason, String detail, ReportStatus status,
                            ReportAction action, AppealStatus appealStatus,
                            Long chatRoomId, String adminNote,
                            List<String> imageUrls,
                            LocalDateTime createdAt, LocalDateTime processedAt) {
        static ReportRow of(Report r) {
            return of(r, List.of());
        }
        static ReportRow of(Report r, List<String> imageUrls) {
            return new ReportRow(r.getId(),
                    r.getReporter().getId(), r.getReporter().getNickname(),
                    r.getTargetUser().getId(), r.getTargetUser().getNickname(),
                    r.getReason(), r.getDetail(), r.getStatus(),
                    r.getAction(), r.getAppealStatus(),
                    r.getChatRoomId(), r.getAdminNote(),
                    imageUrls,
                    r.getCreatedAt(), r.getProcessedAt());
        }
    }

    public record ActionReq(ReportAction action, String note) {}
    public record AppealReq(AppealStatus resolution, String note) {}

    public record MessageRow(Long id, Long senderId, String senderNickname, String content, LocalDateTime createdAt) {
        static MessageRow of(Message m) {
            return new MessageRow(m.getId(), m.getSender().getId(), m.getSender().getNickname(),
                    m.getContent(), m.getCreatedAt());
        }
    }

    public record InquiryRow(Long id, Long userId, String userNickname, String userEmail,
                             InquiryType type, InquiryStatus status, String title, String content,
                             LocalDateTime createdAt) {
        static InquiryRow of(Inquiry i) {
            // userEmail: 계정 이메일이 아니라 문의 접수 시점에 저장된 값 — 탈퇴로 계정 이메일이 null이 돼도 답장 가능하도록.
            return new InquiryRow(i.getId(),
                    i.getUser().getId(), i.getUser().getNickname(), i.getEmail(),
                    i.getType(), i.getStatus(), i.getTitle(), i.getContent(), i.getCreatedAt());
        }
    }

    public record InquiryStatusReq(InquiryStatus status) {}

    public record ArtistRow(Long id, String name, String baseName, String nameKo, String nameAlias,
                            String imageUrl, Nationality nationality, boolean autoFetchConcerts,
                            Long itunesArtistId,
                            String artistViewUrl, String itunesArtistName, boolean itunesAutoLinked,
                            String instagramUrl, String xUrl, String homepageUrl) {
        static ArtistRow of(Artist a) {
            return new ArtistRow(a.getId(), a.getName(), a.getBaseName(), a.getNameKo(),
                    a.getNameAlias(), a.getImageUrl(), a.getNationality(), a.isAutoFetchConcerts(),
                    a.getItunesArtistId(),
                    a.getArtistViewUrl(), a.getItunesArtistName(), a.isItunesAutoLinked(),
                    a.getInstagramUrl(), a.getXUrl(), a.getHomepageUrl());
        }
    }
    /** updated = 반영, unchanged = 바뀐 값 없음, failedRows = 아티스트를 못 찾았거나 값이 잘못된 행 번호(헤더 제외 1부터) */
    // created: 새로 등록한 아티스트 수, failedRows: 반영 안 된 CSV 행 번호(헤더 제외 1부터)
    public record ArtistLinkCsvResult(int created, int updated, int unchanged, List<Long> failedRows) {}

    // PUT이라 공식 링크(instagramUrl·xUrl·homepageUrl)도 통째로 교체된다 - 보내지 않으면 비워진다. http/https 주소만(아니면 400).
    public record ArtistReq(String name, String baseName, String nameKo, String nameAlias,
                            String imageUrl,
                            @Schema(description = "국적(JP 일본, KR 국내, OVERSEAS 해외). 비우거나 보내지 않으면 null(PUT이라 기존 값도 지워진다)",
                                    example = "JP", types = {"string", "null"})
                            Nationality nationality,
                            @Schema(description = "공식 인스타그램 URL. 비우거나 보내지 않으면 삭제",
                                    example = "https://www.instagram.com/yuuri_official", types = {"string", "null"})
                            String instagramUrl,
                            @Schema(description = "공식 X URL. 비우거나 보내지 않으면 삭제",
                                    example = "https://x.com/yuuri_official", types = {"string", "null"})
                            String xUrl,
                            @Schema(description = "공식 홈페이지 URL. 비우거나 보내지 않으면 삭제",
                                    example = "https://yuuri.jp", types = {"string", "null"})
                            String homepageUrl) {}


    /**
     * 승인 결과. 경로의 id(검토 큐)와 새로 만들어진 공연의 id가 다른 테이블 값이라, 이름으로 구분해 돌려준다.
     * 승인 이후 공연 수정·포스터 업로드는 concertId로 한다.
     */
    @Schema(description = "검토 대기 공연 승인 결과")
    public record ImportApproveResp(
            @Schema(description = "승인한 검토 큐 id (요청 경로의 id와 같음)", requiredMode = Schema.RequiredMode.REQUIRED)
            Long importId,
            @Schema(description = "승인으로 새로 만들어진 공연 id. 이후 공연 수정·포스터 업로드에 쓴다",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            Long concertId,
            @Schema(description = "공연에 연결된 공연장 id(공연장 관리). KOPIS 조회 실패로 공연장을 정하지 못했으면 null",
                    types = {"integer", "null"})
            Long venueId) {
        static ImportApproveResp of(Long importId, Concert c) {
            return new ImportApproveResp(importId, c.getId(),
                    c.getLinkedVenue() != null ? c.getLinkedVenue().getId() : null);
        }
    }

    public record ImportRow(Long id, String kopisId, String title, String posterUrl, String venue,
                            LocalDate startDate, LocalDate endDate,
                            Long matchedArtistId, String matchedArtistName,
                            ConcertCategory suggestedCategory, String matchReason,
                            ImportStatus status, Long publishedConcertId, String rejectReason,
                            LocalDateTime collectedAt, LocalDateTime reviewedAt) {
        static ImportRow of(ConcertImport i) {
            return new ImportRow(i.getId(), i.getKopisId(), i.getTitle(), i.getPosterUrl(), i.getVenue(),
                    i.getStartDate(), i.getEndDate(),
                    i.getMatchedArtist() != null ? i.getMatchedArtist().getId() : null,
                    i.getMatchedArtist() != null ? i.getMatchedArtist().getName() : null,
                    i.getSuggestedCategory(), i.getMatchReason(),
                    i.getStatus(), i.getPublishedConcertId(), i.getRejectReason(),
                    i.getCollectedAt(), i.getReviewedAt());
        }
    }

    public record CompanionRow(Long id, Long userId, String userNickname, Long concertId, String concertTitle,
                               String messageToCompanion, boolean visible, boolean sameGenderOnly, LocalDateTime createdAt) {
        static CompanionRow of(CompanionPost p) {
            return new CompanionRow(p.getId(),
                    p.getUser().getId(), p.getUser().getNickname(),
                    p.getConcert().getId(), p.getConcert().getTitle(),
                    p.getMessageToCompanion(), p.isVisible(), p.isSameGenderOnly(), p.getCreatedAt());
        }
    }

    public record AccessLogRow(Long id, Long adminId, String ip, String action, String targetType,
                               Long targetId, String description, LocalDateTime createdAt) {
        static AccessLogRow of(AdminAccessLog l) {
            return new AccessLogRow(l.getId(), l.getAdminId(), l.getIp(), l.getAction(),
                    l.getTargetType(), l.getTargetId(), l.getDescription(), l.getCreatedAt());
        }
    }

    public record MailLogRow(Long id, MailType type, String toEmail, String subject,
                             boolean success, String failReason, LocalDateTime sentAt) {
        static MailLogRow of(MailLog m) {
            return new MailLogRow(m.getId(), m.getType(), m.getToEmail(), m.getSubject(),
                    m.isSuccess(), m.getFailReason(), m.getSentAt());
        }
    }
}
