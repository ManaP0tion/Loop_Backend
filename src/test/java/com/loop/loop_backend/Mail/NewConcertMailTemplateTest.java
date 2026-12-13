package com.loop.loop_backend.Mail;

import com.loop.loop_backend.Mail.dto.NewConcertSummary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 새 공연 소식 메일 요구사항:
// - 광고성 메일이라 제목은 "(광고)"로 시작한다: "(광고) [Loop 신규 공연] 공연명".
//   여러 공연을 한 통에 묶으면 "(광고) [Loop 신규 공연] 새 공연 N개가 등록됐어요"
// - 하단에 알림 설정에서 새 공연 알림을 끄라는 안내를 넣고, "알림 설정"은 알림 설정 화면으로 연결한다
// - 하단에 발신자 정보(이름·이메일·전화번호)를 밝힌다
class NewConcertMailTemplateTest {

    private static final String FRONTEND = "https://loop.example";

    private static final NewConcertSummary YOASOBI = new NewConcertSummary(
            56L, "YOASOBI — ASIA-OCEANIA TOUR “초행성”", "단독 공연", "2026.12.24", "인스파이어 아레나");
    private static final NewConcertSummary FESTIVAL = new NewConcertSummary(
            57L, "루프 뮤직 페스티벌", "페스티벌", "2026.12.30 ~ 2026.12.31", "난지 한강공원");

    private final SpringTemplateEngine engine = engine();

    private static SpringTemplateEngine engine() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }

    private String render(List<NewConcertSummary> concerts) {
        Context context = new Context();
        context.setVariable("recipientNickname", "루프");
        context.setVariable("concerts", concerts);
        context.setVariable("frontendUrl", FRONTEND);
        return engine.process("mail/new-concert-notification", context);
    }

    @Test
    @DisplayName("공연 하나면 제목은 (광고) [Loop 신규 공연] 뒤에 공연명이다")
    void subject_SingleConcert() {
        assertThat(NewConcertSummary.mailSubject(List.of(YOASOBI)))
                .isEqualTo("(광고) [Loop 신규 공연] YOASOBI — ASIA-OCEANIA TOUR “초행성”");
    }

    @Test
    @DisplayName("여러 공연을 묶으면 공연명 대신 등록된 공연 개수를 쓴다")
    void subject_MultipleConcerts() {
        assertThat(NewConcertSummary.mailSubject(List.of(YOASOBI, FESTIVAL)))
                .isEqualTo("(광고) [Loop 신규 공연] 새 공연 2개가 등록됐어요");
    }

    @Test
    @DisplayName("하단에 알림 설정에서 새 공연 알림을 끄라는 안내가 있고 알림 설정 화면으로 연결된다")
    void footer_GuidesToNotificationSettings() {
        String html = render(List.of(YOASOBI));

        assertThat(html).contains("더 이상 새 공연 알림 메일을 받지 않으려면", "에서 새 공연 알림을 꺼주세요.",
                "href=\"https://loop.example/mypage/settings/notice\"");
    }

    @Test
    @DisplayName("하단에 발신자 이름·이메일·전화번호가 있다")
    void footer_ContainsSenderInfo() {
        String html = render(List.of(YOASOBI));

        assertThat(html).contains("루프(Loop) | loop.info.help@gmail.com | 070-4251-8360");
    }

    @Test
    @DisplayName("묶인 공연마다 공연명과 공연 링크가 들어간다")
    void body_ContainsEachConcert() {
        String html = render(List.of(YOASOBI, FESTIVAL));

        assertThat(html).contains("YOASOBI — ASIA-OCEANIA TOUR “초행성”", "루프 뮤직 페스티벌",
                "href=\"https://loop.example/concerts/56\"", "href=\"https://loop.example/concerts/57\"");
    }
}