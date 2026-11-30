package com.loop.loop_backend.Mail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import static org.assertj.core.api.Assertions.assertThat;

// 동행 채팅 메일 요구사항:
// - 새 채팅: "OO님에게 새로운 메시지가 도착했어요" + 보낸 사람 · 공연명(보낸 사람 닉네임에는 '님'을 붙이지 않는다) + 메시지 확인 버튼
// - 미확인 메시지: "OO님, 확인하지 못한 메시지가 있어요" + 메시지 확인 버튼
// - 정보성 메일이라 수신거부 링크 없이, 하단에 채팅 알림 메일은 알림 설정에서 끌 수 있다고 안내한다
class ChatMailTemplateTest {

    private static final String FRONTEND = "https://loop.example";
    private static final String FOOTER = "채팅 알림 메일은";
    private static final String SETTINGS_LINK = "href=\"https://loop.example/settings/notifications\"";

    private final SpringTemplateEngine engine = engine();

    private static SpringTemplateEngine engine() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }

    private String renderNewChat() {
        Context context = new Context();
        context.setVariable("recipientNickname", "루프");
        context.setVariable("partnerNickname", "하루");
        context.setVariable("concertTitle", "유우리 내한공연");
        context.setVariable("frontendUrl", FRONTEND);
        return engine.process("mail/chat-new-notification", context);
    }

    private String renderUnread() {
        Context context = new Context();
        context.setVariable("recipientNickname", "루프");
        context.setVariable("frontendUrl", FRONTEND);
        return engine.process("mail/chat-unread-notification", context);
    }

    @Test
    @DisplayName("새 채팅 메일은 보낸 사람 닉네임에 님을 붙이지 않고 공연명과 함께 보여준다")
    void newChat_ShowsPartnerAndConcert() {
        String html = renderNewChat();

        assertThat(html).contains("님에게 새로운 메시지가 도착했어요", "하루", "유우리 내한공연",
                "지금 확인하고 동행 이야기를 이어가 보세요.", "href=\"https://loop.example/chat\"");
        assertThat(html).doesNotContain("하루</strong>님");
    }

    @Test
    @DisplayName("미확인 메시지 메일은 확인하지 못한 메시지가 있다고 알리고 채팅으로 연결한다")
    void unread_ShowsGuideAndChatLink() {
        String html = renderUnread();

        assertThat(html).contains("확인하지 못한 메시지가 있어요", "동행이 답장을 기다리고 있을 수 있어요.",
                "새로운 메시지를 확인해 보세요.", "href=\"https://loop.example/chat\"");
    }

    @Test
    @DisplayName("두 메일 모두 하단에 알림 설정에서 채팅 알림 메일을 끌 수 있다고 안내하고 수신거부 링크는 없다")
    void footer_GuidesToNotificationSettings() {
        for (String html : new String[]{renderNewChat(), renderUnread()}) {
            assertThat(html).contains(FOOTER, "에서 끌 수 있어요.", SETTINGS_LINK);
            assertThat(html).doesNotContain("수신거부");
        }
    }
}
