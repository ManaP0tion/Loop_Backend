package com.loop.loop_backend.CompanionPost.dto;

import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.WatchStyle;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Set;

/**
 * 동행 프로필 수정 요청. 작성 요청(CompanionRequestDto)과 달리 공연(concertId)·관람일(scheduleId)을 받지 않는다 -
 * 작성한 뒤 공연과 관람일은 바꾸지 않는다(채팅·하트·중복 작성 규칙이 관람일에 묶여 있다).
 * 예전처럼 concertId·scheduleId(또는 watchDay)를 함께 보내도 무시된다(모르는 필드는 읽지 않는다).
 */
@Getter
@NoArgsConstructor
@Schema(description = "동행프로필 수정 요청 DTO. 공연·관람일은 바꿀 수 없어 받지 않는다")
public class CompanionUpdateRequestDto {

    @NotNull(message = "함께 하고 싶은 활동은 필수입니다")
    @Schema(description = "함께 하고 싶은 활동 목록", example = "[\"MEAL\", \"PHOTO\"]")
    private Set<CompanionActivity> activities;

    @Schema(description = "관람 스타일 (함께하고 싶은 것에 공연 관람을 선택했을 때만 의미 있음)", example = "NORMAL")
    private WatchStyle watchStyle;

    @Schema(description = "동행에게 남기는 메시지", example = "같이 즐겁게 봐요!")
    private String messageToCompanion;

    @Schema(description = "같은 성별에게만 연락받기", example = "false")
    private boolean sameGenderOnly;
}
