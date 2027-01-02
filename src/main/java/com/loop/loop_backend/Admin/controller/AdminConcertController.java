package com.loop.loop_backend.Admin.controller;

import com.loop.loop_backend.Admin.controller.AdminController.PageResp;
import com.loop.loop_backend.Admin.service.AdminAccessLogService;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertCreateRequest;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertRow;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertDetailResponse;
import com.loop.loop_backend.Concert.dto.admin.AdminConcertUpdateRequest;
import com.loop.loop_backend.Concert.service.AdminConcertService;
import com.loop.loop_backend.common.exception.CommonResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * 공연 목록·등록·수정(AD-01). 공연 삭제·포스터 업로드·KOPIS 수집은 아직 AdminController에 있다.
 * 흐름: (선별 대기 승인 또는 직접 등록) → 비공개 공연 → 상세 조회·수정 → 수정 화면의 토글로 공개 전환.
 */
@RestController
@RequestMapping("/api/admin/concerts")
@RequiredArgsConstructor
@Tag(name = "Admin Concert", description = "공연 관리 (ADMIN 전용)")
public class AdminConcertController {

    private static final String INVALID_INPUT_EXAMPLE =
            "{\"success\":false,\"message\":\"입력값이 올바르지 않습니다.\",\"code\":400}";
    private static final String CONCERT_NOT_FOUND_EXAMPLE =
            "{\"success\":false,\"message\":\"콘서트를 찾을 수 없습니다.\",\"code\":404}";

    private final AdminConcertService adminConcertService;
    private final AdminAccessLogService accessLog;

    @GetMapping
    @Operation(summary = "등록된 공연 목록",
            description = "공연 관리 페이지의 등록된 공연 목록. 공개·비공개 공연을 모두 보여주고 최근 등록순이다.\n\n" +
                    "- q: 공연명, 공연명 별칭, 아티스트 이름(별칭 포함), 장소(공연장 이름)에서 부분 일치 검색(대소문자 무시)\n" +
                    "- category: 공연 유형으로 거른다 (STAGE 단독 공연 / FESTIVAL 페스티벌)\n" +
                    "- published: true 공개만 / false 비공개만 / 없으면 전체\n" +
                    "- ended: true 지난 공연만(종료일 < 오늘, KST) / false 지난 공연 제외(기간 없는 공연 포함) / 없으면 전체\n\n" +
                    "ticketScheduled(예매 등록 여부)는 예매 일시가 입력된 선예매·일반예매가 하나라도 있으면 true다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공")
    })
    public ResponseEntity<CommonResponse<PageResp<AdminConcertRow>>> list(
            @Parameter(description = "검색어(공연명·별칭·아티스트·장소). 비우면 전체", example = "YUURI")
            @RequestParam(required = false) String q,
            @Parameter(description = "공연 유형. 비우면 전체", example = "STAGE")
            @RequestParam(required = false) ConcertCategory category,
            @Parameter(description = "공개 여부. 비우면 전체", example = "false")
            @RequestParam(required = false) Boolean published,
            @Parameter(description = "지난 공연 여부. 비우면 전체", example = "true")
            @RequestParam(required = false) Boolean ended,
            @Parameter(description = "페이지 번호(0부터)", example = "0")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "페이지 크기", example = "20")
            @RequestParam(defaultValue = "20") int size) {
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
        return ResponseEntity.ok(CommonResponse.success(
                PageResp.from(adminConcertService.search(q, category, published, ended, pageable))));
    }

    @GetMapping("/{id}")
    @Operation(summary = "공연 상세 (수정 화면용)",
            description = "관리자 입력 항목을 모두 돌려준다. schedules는 저장된 공연 일정이 날짜순으로 나오고(scheduleId·DAY·날짜·시각), " +
                    "시각이 미정이면 startTime이 null이다. startDate·endDate는 일정의 첫날·마지막 날(읽기 전용).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공"),
            @ApiResponse(responseCode = "404", description = "공연 없음",
                    content = @Content(examples = @ExampleObject(value = CONCERT_NOT_FOUND_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<AdminConcertDetailResponse>> get(
            @Parameter(description = "공연 id") @PathVariable Long id) {
        return ResponseEntity.ok(CommonResponse.success(adminConcertService.get(id)));
    }

    @PostMapping
    @Operation(summary = "공연 직접 등록",
            description = "KOPIS에 없는 공연용. **항상 비공개로 생성**된다. 포스터는 생성 후 POST /{id}/image로 올리고, " +
                    "필수값을 채운 뒤 수정 API에서 published=true로 공개한다.\n\n" +
                    "**필수**: category, title. 공연 일정(schedules)은 날짜별로 `{ date, startTime }`을 보낸다 - 이어지지 않은 날짜도 되고 " +
                    "순서는 상관없다(날짜순으로 저장, DAY도 날짜순). 시각 미정은 null, 같은 날짜가 두 번이면 400. " +
                    "예매 정보(presales, generalSales)도 함께 보낼 수 있다(블록마다 예매 일시 + 예매처, 예매처 이름 필수).\n\n" +
                    "**숙소(lodgingVisible, lodgingUrl)**는 venueId의 공연장에 저장된다 - 같은 공연장의 다른 공연에도 반영. " +
                    "venueId 없이 노출을 켜거나 링크를 넣으면 400(false·\"\"는 무시).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "등록 성공 (비공개)"),
            @ApiResponse(responseCode = "400",
                    description = "필수값 누락, 공연 일정의 날짜 누락·중복·형식 오류, 예매처 이름 누락, 페스티벌에 아티스트·예상 곡 수, " +
                            "숙소 노출인데 딥링크 없음 등 - 필드 구분 없이 하나로 응답",
                    content = @Content(examples = @ExampleObject(value = INVALID_INPUT_EXAMPLE))),
            @ApiResponse(responseCode = "404", description = "없는 공연장·아티스트")
    })
    public ResponseEntity<CommonResponse<AdminConcertDetailResponse>> create(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @Valid @RequestBody AdminConcertCreateRequest body) {
        AdminConcertDetailResponse created = adminConcertService.create(body);
        accessLog.log(adminId, req, "CREATE_CONCERT", "CONCERT", created.id(), "공연 직접 등록: " + created.title());
        return ResponseEntity.ok(CommonResponse.success(created));
    }

    @PatchMapping("/{id}")
    @Operation(summary = "공연 부분 수정 (공개 전환 포함)",
            description = "**보낸 필드만 바뀐다.** null이거나 보내지 않은 필드는 변경 없음(다른 PATCH API와 같은 규칙).\n\n" +
                    "| 필드 종류 | 보내면 | null·안 보냄 |\n" +
                    "|---|---|---|\n" +
                    "| 값 (title, venueId 등) | 그 값으로 변경 | 유지 |\n" +
                    "| 목록 (titleAliases, schedules, artistIds, presales, generalSales) | 보낸 목록이 새 상태, `[]`는 비움 | 유지 |\n" +
                    "| lodgingUrl, officialSiteUrl, instagramUrl, xUrl | `\"\"`이면 비움 | 유지 |\n\n" +
                    "**관련 상품**은 공연이 아니라 아티스트에 등록한다(PUT /api/admin/artists/{id}/products).\n\n" +
                    "**숙소(lodgingVisible, lodgingUrl)**는 공연이 아니라 **연결된 공연장에 저장**된다 - " +
                    "같은 공연장의 다른 공연에도 함께 반영된다. 같은 요청에서 venueId도 바꾸면 새 공연장에 저장. " +
                    "공연장이 없는 공연에서 노출을 켜거나 링크를 넣으면 400(false·\"\"는 무시). 켜려면 딥링크가 있어야 한다. " +
                    "온오프만 바꿀 때는 `{\"lodgingVisible\": true}`처럼 노출 여부만 보내면 딥링크는 유지된다.\n\n" +
                    "**공개 전환**: 수정 화면의 토글 값을 published로 보낸다. **저장 결과가 공개 상태면** 필수값" +
                    "(유형·공연명·포스터·기간·공연장, 내한 공연이면 아티스트 1명)을 검사하고, 빠지면 400. 비공개는 빈 칸이 있어도 저장된다.\n\n" +
                    "**공연 일정(schedules)**: 날짜별 `{ date, startTime }` 목록 전체를 보낸다. 날짜로 기존 일정과 맞춰서, 같은 날짜는 " +
                    "같은 일정(scheduleId 유지)에 시각만 반영하고, 새 날짜는 추가, 빠진 날짜는 삭제한다. 날짜를 바꾸는 것은 삭제 + 추가다. " +
                    "`[]`는 날짜 미정. startDate·endDate는 일정의 첫날·마지막 날로 자동으로 바뀐다(따로 보내지 않는다).\n\n" +
                    "**일정 보호(409)**: 지워지는 날짜(빠진 날짜·바뀐 날짜)에 동행 프로필이 있으면 CONCERT_SCHEDULE_HAS_COMPANION, " +
                    "라인업이 있으면 CONCERT_SCHEDULE_HAS_LINEUP(둘 다면 동행 쪽). 시각만 바꾸거나 날짜를 추가해 DAY 번호만 밀리는 것은 된다. " +
                    "409면 이 요청의 다른 변경도 모두 반영되지 않는다. " +
                    "페스티벌을 단독 공연으로 바꾸면서 라인업이 있는 날짜를 함께 지우면 409다 - 유형 변경과 날짜 삭제를 따로 저장한다" +
                    "(유형을 먼저 바꾸면 라인업이 지워져 그 뒤 날짜를 지울 수 있다).\n\n" +
                    "**예매 정보(presales, generalSales)**: 수정 화면의 저장 버튼 하나로 함께 저장한다. 블록마다 " +
                    "`{ opensAt, vendors: [{ name, url }] }` - 예매 일시는 미정이면 null, 예매처 이름은 필수, 링크는 선택. " +
                    "목록을 보내면 기존 블록을 모두 지우고 새로 만들어서 블록 id가 바뀐다.\n\n" +
                    "**유형 변경**: 페스티벌로 바꾸면 아티스트·예상 곡 수가 비워진다.\n\n" +
                    "포스터는 POST /{id}/image로만 바꾼다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "수정 성공"),
            @ApiResponse(responseCode = "400",
                    description = "공개 상태인데 필수값 누락(일정을 모두 비운 경우 포함), 공연명 빈 값, 공연 일정의 날짜 누락·중복·형식 오류, 예매처 이름 누락, " +
                            "페스티벌에 아티스트·예상 곡 수, 숙소 노출인데 딥링크 없음, 상품 링크·이미지 주소 누락 또는 http/https가 아님 등 - 필드 구분 없이 하나로 응답",
                    content = @Content(examples = @ExampleObject(value = INVALID_INPUT_EXAMPLE))),
            @ApiResponse(responseCode = "404", description = "없는 공연·공연장·아티스트",
                    content = @Content(examples = @ExampleObject(value = CONCERT_NOT_FOUND_EXAMPLE))),
            @ApiResponse(responseCode = "409", description = "지우려는 날짜에 동행 프로필 또는 라인업이 있음(동행 쪽이 먼저)",
                    content = @Content(examples = {
                            @ExampleObject(name = "동행 프로필", value = "{\"success\":false,\"message\":\"동행 프로필이 있는 공연 날짜는 지우거나 바꿀 수 없습니다.\",\"code\":409}"),
                            @ExampleObject(name = "라인업", value = "{\"success\":false,\"message\":\"라인업이 있는 공연 날짜는 지우거나 바꿀 수 없습니다. 라인업에서 그 날짜를 먼저 빼 주세요.\",\"code\":409}")}))
    })
    public ResponseEntity<CommonResponse<AdminConcertDetailResponse>> update(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @Parameter(description = "공연 id") @PathVariable Long id,
            @Valid @RequestBody AdminConcertUpdateRequest body) {
        AdminConcertDetailResponse updated = adminConcertService.update(id, body);
        accessLog.log(adminId, req, "UPDATE_CONCERT", "CONCERT", id,
                "공연 수정: " + updated.title() + (updated.published() ? " (공개)" : " (비공개)"));
        return ResponseEntity.ok(CommonResponse.success(updated));
    }
}