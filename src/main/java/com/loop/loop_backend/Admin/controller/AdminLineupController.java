package com.loop.loop_backend.Admin.controller;

import com.loop.loop_backend.Admin.service.AdminAccessLogService;
import com.loop.loop_backend.Artist.domain.Nationality;
import com.loop.loop_backend.Artist.repository.ArtistRepository;
import com.loop.loop_backend.Lineup.dto.LineupAddRequest;
import com.loop.loop_backend.Lineup.dto.LineupItemResponse;
import com.loop.loop_backend.Lineup.dto.LineupPatchRequests;
import com.loop.loop_backend.Lineup.service.LineupService;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.CommonResponse;
import com.loop.loop_backend.common.exception.ErrorCode;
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
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.io.input.BOMInputStream;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * 라인업 관리(AD-04) - 페스티벌 전용. 모든 변경은 즉시 저장되고 응답은 항상 그 공연의 라인업 전체(노출 순서대로)다.
 */
@RestController
@RequestMapping("/api/admin/concerts/{concertId}/lineup")
@RequiredArgsConstructor
@Tag(name = "Admin Lineup", description = "페스티벌 라인업 관리 (ADMIN 전용). " +
        "모든 변경은 즉시 저장되고, 응답은 항상 그 공연의 라인업 전체(노출 순서대로)다. " +
        "헤드라이너는 예상 셋리스트를 운영하고, lineupId가 셋리스트 API의 performanceId다. " +
        "노출 순서가 페스티벌 페이지 라인업 전체 탭에 그대로 반영된다.")
public class AdminLineupController {

    private static final String INVALID_INPUT_EXAMPLE =
            "{\"success\":false,\"message\":\"입력값이 올바르지 않습니다.\",\"code\":400}";
    private static final String NOT_FOUND_EXAMPLE =
            "{\"success\":false,\"message\":\"라인업 항목을 찾을 수 없습니다.\",\"code\":404}";
    private static final String DUPLICATE_EXAMPLE =
            "{\"success\":false,\"message\":\"이미 같은 DAY 라인업에 있는 아티스트입니다.\",\"code\":409}";
    private static final String SETLIST_DATA_EXAMPLE =
            "{\"success\":false,\"message\":\"셋리스트나 투표가 있는 출연 정보는 지우거나 셋리 투표 대상에서 뺄 수 없습니다.\",\"code\":409}";

    private final LineupService lineupService;
    private final ArtistRepository artistRepository;
    private final AdminAccessLogService accessLog;

    @GetMapping
    @Operation(summary = "라인업 목록", description = "노출 순서대로 전체. DAY 탭은 각 항목의 days로 프론트에서 거른다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공 (라인업이 없으면 빈 목록)"),
            @ApiResponse(responseCode = "404", description = "공연 없음")
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> list(
            @Parameter(description = "공연 PK") @PathVariable Long concertId) {
        return ResponseEntity.ok(CommonResponse.success(lineupService.list(concertId)));
    }

    @PostMapping
    @Operation(summary = "라인업 추가",
            description = "두 방식 중 하나만 보낸다. 추가한 항목은 맨 뒤에 붙는다.\n\n" +
                    "| 방식 | 요청 |\n" +
                    "|---|---|\n" +
                    "| DB 선택 | `{\"day\": 1, \"artistIds\": [3, 7]}` |\n" +
                    "| 직접 입력 | `{\"day\": 1, \"name\": \"Vaundy\", \"imageUrl\": \"https://...\", \"nationality\": \"KR\"}` - 아티스트 DB에도 저장된다. nationality(JP/KR/OVERSEAS) 생략 시 null |\n\n" +
                    "이미 라인업에 있는 아티스트를 다른 DAY로 추가하면 새 항목이 생기지 않고 그 항목의 `days`에 DAY가 더해진다" +
                    "(셋리스트·투표는 아티스트당 하나). 같은 DAY에 이미 있으면 409이고 아무것도 추가되지 않는다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "추가 성공"),
            @ApiResponse(responseCode = "400",
                    description = "페스티벌이 아님, 이 공연의 일정이 아닌 scheduleId(날짜 미정 포함), artistIds와 name을 둘 다 보내거나 둘 다 안 보냄, category에 페스티벌 값",
                    content = @Content(examples = @ExampleObject(value = INVALID_INPUT_EXAMPLE))),
            @ApiResponse(responseCode = "404", description = "공연 또는 아티스트 없음"),
            @ApiResponse(responseCode = "409", description = "같은 날(일정)에 이미 있는 아티스트",
                    content = @Content(examples = @ExampleObject(value = DUPLICATE_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> add(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @Valid @RequestBody LineupAddRequest body) {
        List<LineupItemResponse> result = lineupService.add(concertId, body);
        accessLog.log(adminId, req, "ADD_LINEUP", "CONCERT", concertId, "라인업 추가: 일정 " + body.scheduleId());
        return ResponseEntity.ok(CommonResponse.success(result));
    }

    @PutMapping("/{lineupId}/days")
    @Operation(summary = "출연일 변경",
            description = "출연 일정 목록(scheduleIds)을 통째로 바꾼다. 같은 아티스트는 공연당 항목 하나이고, 셋리스트·투표도 그 항목에 하나다(출연일을 바꿔도 그대로).\n\n" +
                    "빈 목록이나 이 공연의 일정이 아닌 id는 400. 출연을 없애려면 항목을 삭제한다. " +
                    "아티스트 이름·이미지 수정은 아티스트 관리 화면에서 한다(라인업은 아티스트 값을 그대로 쓴다).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "변경 성공"),
            @ApiResponse(responseCode = "400", description = "빈 목록, 이 공연의 일정이 아닌 id",
                    content = @Content(examples = @ExampleObject(value = INVALID_INPUT_EXAMPLE))),
            @ApiResponse(responseCode = "404", description = "공연 또는 라인업 항목 없음",
                    content = @Content(examples = @ExampleObject(value = NOT_FOUND_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> replaceSchedules(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @Parameter(description = "라인업 항목 PK") @PathVariable Long lineupId,
            @Valid @RequestBody LineupPatchRequests.Days body) {
        List<LineupItemResponse> result = lineupService.replaceSchedules(concertId, lineupId, body.scheduleIds());
        accessLog.log(adminId, req, "UPDATE_LINEUP", "CONCERT", concertId, "라인업 출연일 변경: " + lineupId);
        return ResponseEntity.ok(CommonResponse.success(result));
    }

    @DeleteMapping("/{lineupId}")
    @Operation(summary = "라인업 항목 삭제",
            description = "완전히 지운다. 아티스트는 아티스트 DB에 남는다. 셋리스트나 투표가 있는 헤드라이너는 지울 수 없다(409).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "삭제 성공"),
            @ApiResponse(responseCode = "404", description = "공연 또는 라인업 항목 없음",
                    content = @Content(examples = @ExampleObject(value = NOT_FOUND_EXAMPLE))),
            @ApiResponse(responseCode = "409", description = "셋리스트·투표가 있는 항목 - PERFORMANCE_HAS_SETLIST_DATA",
                    content = @Content(examples = @ExampleObject(value = SETLIST_DATA_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> delete(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @Parameter(description = "라인업 항목 PK") @PathVariable Long lineupId) {
        List<LineupItemResponse> result = lineupService.delete(concertId, lineupId);
        accessLog.log(adminId, req, "DELETE_LINEUP", "CONCERT", concertId, "라인업 삭제: " + lineupId);
        return ResponseEntity.ok(CommonResponse.success(result));
    }

    @PatchMapping("/{lineupId}/order")
    @Operation(summary = "순서 한 칸 이동",
            description = "바로 앞(UP)/뒤(DOWN) 항목과 자리를 바꾼다. 헤드라이너 여부와 상관없이 움직인다. " +
                    "맨 앞에서 UP, 맨 뒤에서 DOWN은 변화 없이 200.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "이동 성공"),
            @ApiResponse(responseCode = "404", description = "공연 또는 라인업 항목 없음",
                    content = @Content(examples = @ExampleObject(value = NOT_FOUND_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> move(
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @Parameter(description = "라인업 항목 PK") @PathVariable Long lineupId,
            @Valid @RequestBody LineupPatchRequests.Order body) {
        return ResponseEntity.ok(CommonResponse.success(lineupService.move(concertId, lineupId, body.direction())));
    }

    @PutMapping("/order")
    @Operation(summary = "노출 순서 통째 교체(드래그 정렬)",
            description = "공연의 라인업 항목 PK 전체를 새 노출 순서대로 보낸다. DAY 탭에서 끌어 옮긴 결과도 전체 순서로 바꿔 보낸다. " +
                    "항목이 빠지거나 남으면(그 사이 추가·삭제 포함) 400.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "변경 성공"),
            @ApiResponse(responseCode = "400", description = "공연의 항목 전체와 다른 목록"),
            @ApiResponse(responseCode = "404", description = "공연 없음",
                    content = @Content(examples = @ExampleObject(value = NOT_FOUND_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> reorder(
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @Valid @RequestBody LineupPatchRequests.Reorder body) {
        return ResponseEntity.ok(CommonResponse.success(lineupService.reorder(concertId, body.lineupIds())));
    }

    @PatchMapping("/{lineupId}/expected-song-count")
    @Operation(summary = "예상 곡 수",
            description = "셋리 투표 대상(헤드라이너·셋리 투표를 켠 아티스트) 예상 셋리스트의 n(최대 선택 곡 수·하이라이트 개수·적중률 상위 n곡). " +
                    "null이면 비움 - 셋리스트에서 20곡으로 처리. 셋리 투표 대상이 아니면 400.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "변경 성공"),
            @ApiResponse(responseCode = "400", description = "셋리 투표 대상 아님, 1 미만",
                    content = @Content(examples = @ExampleObject(value = INVALID_INPUT_EXAMPLE))),
            @ApiResponse(responseCode = "404", description = "공연 또는 라인업 항목 없음",
                    content = @Content(examples = @ExampleObject(value = NOT_FOUND_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> changeExpectedSongCount(
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @Parameter(description = "라인업 항목 PK") @PathVariable Long lineupId,
            @Valid @RequestBody LineupPatchRequests.ExpectedSongCount body) {
        return ResponseEntity.ok(CommonResponse.success(
                lineupService.changeExpectedSongCount(concertId, lineupId, body.expectedSongCount())));
    }

    @PatchMapping("/{lineupId}/headliner")
    @Operation(summary = "헤드라이너 지정/해제",
            description = "헤드라이너는 셋리 투표 대상에 자동으로 들어간다. 셋리 투표 대상은 헤드라이너 포함 최대 3명이라, " +
                    "지정해서 3명을 넘으면 400(이미 셋리 투표를 켠 아티스트를 헤드라이너로 바꾸는 건 인원이 그대로라 가능). " +
                    "지정할 때 예상 곡 수가 비어 있으면 20곡. " +
                    "해제하면 셋리 투표를 따로 켜 두지 않은 경우 대상에서 빠지므로, 셋리스트나 투표가 있으면 해제할 수 없다(409).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "변경 성공"),
            @ApiResponse(responseCode = "400", description = "셋리 투표 대상이 3명을 넘음",
                    content = @Content(examples = @ExampleObject(value = INVALID_INPUT_EXAMPLE))),
            @ApiResponse(responseCode = "404", description = "공연 또는 라인업 항목 없음",
                    content = @Content(examples = @ExampleObject(value = NOT_FOUND_EXAMPLE))),
            @ApiResponse(responseCode = "409", description = "셋리스트·투표가 있어 셋리 투표 대상에서 빠지는 해제 - PERFORMANCE_HAS_SETLIST_DATA",
                    content = @Content(examples = @ExampleObject(value = SETLIST_DATA_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> changeHeadliner(
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @Parameter(description = "라인업 항목 PK") @PathVariable Long lineupId,
            @Valid @RequestBody LineupPatchRequests.Headliner body) {
        return ResponseEntity.ok(CommonResponse.success(
                lineupService.changeHeadliner(concertId, lineupId, body.headliner())));
    }

    @PatchMapping("/{lineupId}/setlist-vote")
    @Operation(summary = "셋리 투표 켜기/끄기",
            description = "켜면 유저 화면의 셋리 투표 칩(setlistVoteArtists)에 나오고 셋리스트·투표가 열린다. " +
                    "헤드라이너는 자동으로 대상이라 이 토글은 헤드라이너가 아닌 아티스트용이다.\n\n" +
                    "- 셋리 투표 대상은 헤드라이너 포함 최대 3명 - 넘으면 400\n" +
                    "- 켤 때 예상 곡 수가 비어 있으면 20곡\n" +
                    "- 헤드라이너를 끄려 하면 400(항상 대상)\n" +
                    "- 셋리스트나 투표가 있으면 끌 수 없다(409)")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "변경 성공 - 라인업 전체"),
            @ApiResponse(responseCode = "400", description = "셋리 투표 대상이 3명을 넘음, 헤드라이너 끄기, 페스티벌 아님",
                    content = @Content(examples = @ExampleObject(value = INVALID_INPUT_EXAMPLE))),
            @ApiResponse(responseCode = "404", description = "공연 또는 라인업 항목 없음",
                    content = @Content(examples = @ExampleObject(value = NOT_FOUND_EXAMPLE))),
            @ApiResponse(responseCode = "409", description = "셋리스트·투표가 있는 아티스트의 셋리 투표 끄기 - PERFORMANCE_HAS_SETLIST_DATA",
                    content = @Content(examples = @ExampleObject(value = SETLIST_DATA_EXAMPLE)))
    })
    public ResponseEntity<CommonResponse<List<LineupItemResponse>>> changeSetlistVote(
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @Parameter(description = "라인업 항목 PK") @PathVariable Long lineupId,
            @Valid @RequestBody LineupPatchRequests.SetlistVote body) {
        return ResponseEntity.ok(CommonResponse.success(
                lineupService.changeSetlistVote(concertId, lineupId, body.enabled())));
    }

    // ================= CSV 업로드 =================

    public record LineupCsvResult(int added, int skipped, List<Long> failedRows) {}

    @PostMapping(value = "/csv", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "라인업 CSV 업로드",
            description = "UTF-8(BOM 허용). 헤더: name(필수), date(필수, 공연 날짜 yyyy-MM-dd), nationality(JP/KR/OVERSEAS, 생략 가능). "
                    + "date는 공연에 등록된 일정의 날짜여야 한다 - 등록되지 않은 날짜면 그 행은 실패(다른 날에 붙이지 않는다). "
                    + "이름이 아티스트 DB에 1건 있으면 그 아티스트로 연결하고, 없으면 새로 등록한다. "
                    + "같은 이름이 여럿이면 그 행은 실패. 이미 같은 날에 있으면 건너뛴다(skipped).")
    // 트랜잭션은 행마다 lineupService.add가 연다. 여기서 묶으면 한 행의 실패가 rollback-only를 남겨 전체가 500이 된다.
    public ResponseEntity<CommonResponse<LineupCsvResult>> importLineupCsv(
            @AuthenticationPrincipal Long adminId, HttpServletRequest req,
            @Parameter(description = "공연 PK") @PathVariable Long concertId,
            @RequestPart("file") MultipartFile file) throws IOException {

        if (file.isEmpty()) throw new BusinessException(ErrorCode.EMPTY_FILE);
        int added = 0, skipped = 0;
        List<Long> failedRows = new ArrayList<>();

        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader().setSkipHeaderRecord(true).setTrim(true).setIgnoreEmptyLines(true).build();
        try (Reader reader = new InputStreamReader(
                BOMInputStream.builder().setInputStream(file.getInputStream()).get(), StandardCharsets.UTF_8)) {
            for (CSVRecord r : format.parse(reader)) {
                String name = csvColumn(r, "name").trim();
                String dateStr = csvColumn(r, "date").trim();
                String nat = csvColumn(r, "nationality").trim();
                if (name.isEmpty() || dateStr.isEmpty()) {
                    failedRows.add(r.getRecordNumber());
                    continue;
                }
                LocalDate date;
                try { date = LocalDate.parse(dateStr); } catch (DateTimeParseException e) {
                    failedRows.add(r.getRecordNumber());
                    continue;
                }
                Nationality nationality = null;
                if (!nat.isEmpty()) {
                    try { nationality = Nationality.valueOf(nat); } catch (IllegalArgumentException e) {
                        failedRows.add(r.getRecordNumber());
                        continue;
                    }
                }
                try {
                    // 등록되지 않은 공연 날짜면 INVALID_CONCERT_SCHEDULE → 그 행 실패
                    Long scheduleId = lineupService.scheduleIdOn(concertId, date);
                    // DB에 이름이 1건 → artistIds 모드, 0건 → 직접 입력 모드, 2건 이상 → 실패
                    var found = artistRepository.findAllByName(name);
                    LineupAddRequest addReq;
                    if (found.size() == 1) {
                        addReq = new LineupAddRequest(scheduleId, List.of(found.get(0).getId()), null, null, null);
                    } else if (found.isEmpty()) {
                        addReq = new LineupAddRequest(scheduleId, null, name, null, nationality);
                    } else {
                        failedRows.add(r.getRecordNumber());
                        continue;
                    }
                    lineupService.add(concertId, addReq);
                    added++;
                } catch (BusinessException e) {
                    if (e.getErrorCode() == ErrorCode.DUPLICATE_LINEUP) {
                        skipped++;
                    } else {
                        failedRows.add(r.getRecordNumber());
                    }
                } catch (IllegalArgumentException e) {
                    failedRows.add(r.getRecordNumber());
                }
            }
        } catch (IllegalArgumentException | IllegalStateException | UncheckedIOException e) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST_FORMAT);
        }
        accessLog.log(adminId, req, "IMPORT_LINEUP_CSV", "CONCERT", concertId,
                "라인업 CSV: 추가 " + added + ", 건너뜀 " + skipped + ", 실패 " + failedRows.size());
        return ResponseEntity.ok(CommonResponse.success(new LineupCsvResult(added, skipped, failedRows)));
    }

    private static String csvColumn(CSVRecord r, String name) {
        return r.isMapped(name) && r.isSet(name) ? r.get(name) : "";
    }
}
