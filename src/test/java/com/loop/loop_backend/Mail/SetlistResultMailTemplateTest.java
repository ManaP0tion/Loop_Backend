package com.loop.loop_backend.Mail;

import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import static org.assertj.core.api.Assertions.assertThat;

// 셋리스트 결과 메일(NO.69): 공연명·공연 후 페이지 링크·수신거부(알림 설정) 링크가 들어가고, 적중률 수치는 넣지 않는다.
// 문구는 '희망 곡 중 실제로 연주된 곡' 기준이다(적중률 표현을 쓰지 않는다).
class SetlistResultMailTemplateTest {

    @Test
    void 공연_링크와_수신거부_링크가_렌더링된다() {
        String html = render("루프");

        assertThat(html).contains("YUURI LIVE", "루프",
                "href=\"https://loop.example/concerts/42\"",
                "href=\"https://loop.example/mypage/settings/notice\"");
        assertThat(html).doesNotContain("%");
    }

    @Test
    void 본문과_버튼은_희망_곡_기준_문구로_안내한다() {
        String html = render("루프");

        assertThat(html).contains(
                "YUURI LIVE</strong> 실제 셋리스트가 공개됐어요.🎤",
                "루프</strong>님의 희망 곡 중 실제로 연주된 곡은 몇 곡일까요?",
                "내 희망 곡 결과 확인하기",
                "더 이상 셋리스트 결과 메일을 받지 않으려면");
        assertThat(html).doesNotContain("적중률");
    }

    @Test
    void 닉네임이_없으면_회원으로_부른다() {
        String html = render(null);

        assertThat(html).contains("회원</strong>님의 희망 곡 중 실제로 연주된 곡은 몇 곡일까요?");
    }

    private static String render(String nickname) {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);

        Context context = new Context();
        context.setVariable("recipientNickname", nickname);
        context.setVariable("concertId", 42L);
        context.setVariable("concertTitle", "YUURI LIVE");
        context.setVariable("frontendUrl", "https://loop.example");

        return engine.process("mail/setlist-result-notification", context);
    }
}
