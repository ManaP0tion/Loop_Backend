package com.loop.loop_backend.Chat.service;

import com.loop.loop_backend.Block.repository.BlockRepository;
import com.loop.loop_backend.Chat.domain.ChatParticipant;
import com.loop.loop_backend.Chat.domain.ChatRoom;
import com.loop.loop_backend.Chat.domain.ChatRoomType;
import com.loop.loop_backend.Chat.domain.Message;
import com.loop.loop_backend.Chat.domain.MessageType;
import com.loop.loop_backend.Chat.domain.ParticipantRole;
import com.loop.loop_backend.Chat.domain.ParticipantStatus;
import com.loop.loop_backend.Chat.dto.ChatMessageDto;
import com.loop.loop_backend.Chat.dto.ChatMessagesResponseDto;
import com.loop.loop_backend.Chat.dto.ChatRoomResponseDto;
import com.loop.loop_backend.Chat.dto.ChatRoomSummaryDto;
import com.loop.loop_backend.Chat.dto.StartDirectChatRequestDto;
import com.loop.loop_backend.Chat.repository.ChatParticipantRepository;
import com.loop.loop_backend.Chat.repository.ChatRoomRepository;
import com.loop.loop_backend.Chat.repository.MessageRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Mail.service.MailService;
import com.loop.loop_backend.Report.repository.ReportRepository;
import com.loop.loop_backend.Storage.service.S3StorageService;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.support.ConcertFixtures;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ChatParticipant/Message 레포지토리를 Mockito mock 위에 인메모리 리스트로 얹어 실제 DB처럼
 * 동작하게 만들고(BlockServiceImplTest와 동일한 방식), 그 위에서 ChatServiceImpl의 실제 동작을
 * "회원 탈퇴가 채팅에 미치는 영향"이라는 요구사항 관점에서 블랙박스로 검증한다.
 *
 * 검증하는 요구사항 3가지:
 *  1) 탈퇴한 사람 자신 - 채팅방이 목록에서 사라져야 하고, 재가입해도 다시 보이면 안 된다.
 *  2) 상대방 - 상대가 탈퇴해도 채팅방/이력을 계속 볼 수 있어야 하지만, 메시지 전송은 막혀야 한다.
 *  3) 재가입 후 같은 상대와 대화를 재개해도, 재가입한 본인에게는 탈퇴 이전 이력이 다시 보이면
 *     안 되고(messageVisibleFrom 커트라인), 상대방에게는 그대로 보여야 한다.
 *
 * 파생 쿼리 메서드 이름 자체가 올바른 JPQL로 변환되는지는 이 테스트로는 검증되지 않는다
 * (Mockito는 실제 Spring Data 파싱을 거치지 않음) - 그 부분은 MessageRepositoryTest(@DataJpaTest)가 담당.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatServiceImplTest {

    @Mock ChatRoomRepository chatRoomRepository;
    @Mock ChatParticipantRepository chatParticipantRepository;
    @Mock MessageRepository messageRepository;
    @Mock BlockRepository blockRepository;
    @Mock ReportRepository reportRepository;
    @Mock UserRepository userRepository;
    @Mock CompanionPostRepository companionPostRepository;
    @Mock MailService mailService;
    @Mock SimpMessagingTemplate messagingTemplate;
    // TransactionTemplate은 목으로 만들되, execute()가 실제 트랜잭션 없이 콜백만 바로 실행하도록
    // stub한다(아래 setUp 참고) — startDirectChat()의 재입장 분기를 테스트하기 위해 필요.
    // EntityManager는 여전히 목으로도 안 만듦: 재입장 케이스(기존 방 재사용)는 createDirectRoom()을
    // 안 타서 em을 전혀 안 쓴다 — em이 필요한 건 "방을 새로 만드는" 경로뿐이고 그건 이번 테스트 대상이 아님.
    @Mock TransactionTemplate transactionTemplate;
    // 이미지 전송 테스트용 - 업로드 결과(S3 key)와 presigned URL만 흉내 낸다
    @Mock S3StorageService s3StorageService;
    @Mock EntityManager em;
    @InjectMocks ChatServiceImpl chatService;

    // ── 인메모리 "DB" ────────────────────────────────────────────────────────
    private final List<ChatParticipant> participantTable = new ArrayList<>();
    private final List<Message> messageTable = new ArrayList<>();
    private final Map<Long, User> userTable = new HashMap<>();
    private final AtomicLong messageClock = new AtomicLong();
    private LocalDateTime clockBase;

    @BeforeEach
    void setUp() {
        participantTable.clear();
        messageTable.clear();
        userTable.clear();
        messageClock.set(0);
        clockBase = LocalDateTime.of(2026, 1, 1, 0, 0, 0);

        when(userRepository.findById(anyLong()))
                .thenAnswer(inv -> Optional.ofNullable(userTable.get(inv.getArgument(0, Long.class))));

        when(chatParticipantRepository.findByUser_IdAndStatus(anyLong(), any(ParticipantStatus.class)))
                .thenAnswer(inv -> participantTable.stream()
                        .filter(p -> p.getUser().getId().equals(inv.getArgument(0, Long.class)))
                        .filter(p -> p.getStatus() == inv.getArgument(1, ParticipantStatus.class))
                        .collect(Collectors.toList()));

        when(chatParticipantRepository.findByChatRoom_IdAndStatus(anyLong(), any(ParticipantStatus.class)))
                .thenAnswer(inv -> participantTable.stream()
                        .filter(p -> p.getChatRoom().getId().equals(inv.getArgument(0, Long.class)))
                        .filter(p -> p.getStatus() == inv.getArgument(1, ParticipantStatus.class))
                        .collect(Collectors.toList()));

        when(chatParticipantRepository.findByChatRoom_Id(anyLong()))
                .thenAnswer(inv -> participantTable.stream()
                        .filter(p -> p.getChatRoom().getId().equals(inv.getArgument(0, Long.class)))
                        .collect(Collectors.toList()));

        when(chatParticipantRepository.findByChatRoom_IdAndUser_Id(anyLong(), anyLong()))
                .thenAnswer(inv -> participantTable.stream()
                        .filter(p -> p.getChatRoom().getId().equals(inv.getArgument(0, Long.class)))
                        .filter(p -> p.getUser().getId().equals(inv.getArgument(1, Long.class)))
                        .findFirst());

        when(chatParticipantRepository.existsByChatRoom_IdAndUser_IdAndStatus(
                anyLong(), anyLong(), any(ParticipantStatus.class)))
                .thenAnswer(inv -> participantTable.stream().anyMatch(p ->
                        p.getChatRoom().getId().equals(inv.getArgument(0, Long.class))
                                && p.getUser().getId().equals(inv.getArgument(1, Long.class))
                                && p.getStatus() == inv.getArgument(2, ParticipantStatus.class)));

        when(chatRoomRepository.findActiveRoomsByUserId(anyLong()))
                .thenAnswer(inv -> participantTable.stream()
                        .filter(p -> p.getUser().getId().equals(inv.getArgument(0, Long.class)))
                        .filter(p -> p.getStatus() == ParticipantStatus.ACTIVE)
                        .map(ChatParticipant::getChatRoom)
                        .distinct()
                        .collect(Collectors.toList()));

        when(chatRoomRepository.findById(anyLong()))
                .thenAnswer(inv -> participantTable.stream()
                        .map(ChatParticipant::getChatRoom)
                        .filter(r -> r.getId().equals(inv.getArgument(0, Long.class)))
                        .findFirst());

        // startDirectChat()의 "LINE 방식" 방 재사용 판단에 쓰임 — 참여자 상태 무관하게 두 유저가
        // 다 참여 중인 DIRECT 방을 찾는 실제 쿼리와 동일한 의미로 구현.
        when(chatRoomRepository.findDirectRoomsBetweenAnyStatus(anyLong(), anyLong()))
                .thenAnswer(inv -> {
                    Long u1 = inv.getArgument(0, Long.class);
                    Long u2 = inv.getArgument(1, Long.class);
                    return participantTable.stream()
                            .map(ChatParticipant::getChatRoom)
                            .filter(r -> r.getType() == ChatRoomType.DIRECT)
                            .distinct()
                            .filter(r -> participantTable.stream().anyMatch(p -> p.getChatRoom().equals(r) && p.getUser().getId().equals(u1)))
                            .filter(r -> participantTable.stream().anyMatch(p -> p.getChatRoom().equals(r) && p.getUser().getId().equals(u2)))
                            .collect(Collectors.toList());
                });

        // startDirectChat()이 트랜잭션 밖에서 응답을 조립할 때 쓰는 프로젝션 조회
        when(chatRoomRepository.findSummaryById(anyLong()))
                .thenAnswer(inv -> participantTable.stream()
                        .map(ChatParticipant::getChatRoom)
                        .filter(r -> r.getId().equals(inv.getArgument(0, Long.class)))
                        .findFirst()
                        .map(r -> new ChatRoomSummaryDto(r.getId(), r.getName(), r.getType(), r.getCreatedAt(),
                                r.getPost() != null ? r.getPost().getId() : null, r.getConcertId())));

        // TransactionTemplate.execute()는 실제로는 트랜잭션을 열고 콜백을 실행하는데, 여기선 실제
        // 트랜잭션 없이 콜백만 즉시 실행해준다. SimpleTransactionStatus는 스프링이 이런 테스트
        // 용도로 제공하는 더미 TransactionStatus라 실제 DB/트랜잭션 매니저 없이도 쓸 수 있다.
        when(transactionTemplate.execute(org.mockito.ArgumentMatchers.<TransactionCallback<Object>>any()))
                .thenAnswer(inv -> {
                    TransactionCallback<?> callback = inv.getArgument(0);
                    return callback.doInTransaction(new SimpleTransactionStatus());
                });

        // save()는 실제 @CreationTimestamp처럼 createdAt을 채워준다. 단, 벽시계(now()) 대신
        // 호출할 때마다 1초씩 증가하는 가상 시계를 써서, 같은 테스트 안에서 여러 메시지를 빠르게
        // 저장해도 시각이 절대 겹치지 않게 한다 (겹치면 "커트라인 이후" 여부를 나노초 단위
        // 타이밍에 의존하게 되어 테스트가 불안정해짐).
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            if (m.getCreatedAt() == null) {
                ReflectionTestUtils.setField(m, "createdAt", clockBase.plusSeconds(messageClock.incrementAndGet()));
            }
            messageTable.add(m);
            return m;
        });

        when(messageRepository.findByChatRoom_IdOrderByCreatedAtDesc(anyLong(), any(Pageable.class)))
                .thenAnswer(inv -> messagesSince(inv.getArgument(0, Long.class), null));

        when(messageRepository.findByChatRoom_IdAndCreatedAtAfterOrderByCreatedAtDesc(
                anyLong(), any(LocalDateTime.class), any(Pageable.class)))
                .thenAnswer(inv -> messagesSince(inv.getArgument(0, Long.class), inv.getArgument(1, LocalDateTime.class)));

        when(messageRepository.findTopByChatRoom_IdOrderByCreatedAtDesc(anyLong()))
                .thenAnswer(inv -> latestMessage(inv.getArgument(0, Long.class), null));

        when(messageRepository.findTopByChatRoom_IdAndCreatedAtAfterOrderByCreatedAtDesc(
                anyLong(), any(LocalDateTime.class)))
                .thenAnswer(inv -> latestMessage(inv.getArgument(0, Long.class), inv.getArgument(1, LocalDateTime.class)));

        when(messageRepository.countByChatRoom_IdAndSender_IdNotAndIsReadFalse(anyLong(), anyLong()))
                .thenAnswer(inv -> unreadCount(inv.getArgument(0, Long.class), inv.getArgument(1, Long.class), null));

        when(messageRepository.countByChatRoom_IdAndSender_IdNotAndIsReadFalseAndCreatedAtAfter(
                anyLong(), anyLong(), any(LocalDateTime.class)))
                .thenAnswer(inv -> unreadCount(
                        inv.getArgument(0, Long.class), inv.getArgument(1, Long.class), inv.getArgument(2, LocalDateTime.class)));
    }

    private Slice<Message> messagesSince(Long roomId, LocalDateTime cutoff) {
        List<Message> list = messageTable.stream()
                .filter(m -> m.getChatRoom().getId().equals(roomId))
                .filter(m -> cutoff == null || m.getCreatedAt().isAfter(cutoff))
                .sorted(Comparator.comparing(Message::getCreatedAt).reversed())
                .collect(Collectors.toList());
        return new SliceImpl<>(list);
    }

    private Optional<Message> latestMessage(Long roomId, LocalDateTime cutoff) {
        return messageTable.stream()
                .filter(m -> m.getChatRoom().getId().equals(roomId))
                .filter(m -> cutoff == null || m.getCreatedAt().isAfter(cutoff))
                .max(Comparator.comparing(Message::getCreatedAt));
    }

    private long unreadCount(Long roomId, Long excludeSenderId, LocalDateTime cutoff) {
        return messageTable.stream()
                .filter(m -> m.getChatRoom().getId().equals(roomId))
                .filter(m -> m.getSender() == null || !m.getSender().getId().equals(excludeSenderId))
                .filter(m -> !m.isRead())
                .filter(m -> cutoff == null || m.getCreatedAt().isAfter(cutoff))
                .count();
    }

    // ── 픽스처 헬퍼 ──────────────────────────────────────────────────────────

    private User user(long id, String nickname) {
        User user = User.builder()
                .authProvider(AuthProvider.KAKAO)
                .providerId("provider-" + id)
                .status(Status.ACTIVE)
                .onboardingCompleted(true)
                .build();
        user.updateUserProfile(nickname, null);
        ReflectionTestUtils.setField(user, "id", id);
        userTable.put(id, user);
        return user;
    }

    private ChatRoom room(long id, ChatRoomType type) {
        ChatRoom room = ChatRoom.builder().type(type).build();
        ReflectionTestUtils.setField(room, "id", id);
        return room;
    }

    private ChatParticipant participant(ChatRoom room, User user, ParticipantStatus status) {
        ChatParticipant participant = ChatParticipant.builder()
                .chatRoom(room).user(user).role(ParticipantRole.MEMBER).status(status).build();
        participantTable.add(participant);
        return participant;
    }

    private Message seedMessage(ChatRoom room, User sender, String content) {
        return messageRepository.save(Message.builder()
                .chatRoom(room).sender(sender).type(MessageType.USER).content(content).build());
    }

    // ── 1) 탈퇴자 본인: 목록에서 사라져야 한다 ──────────────────────────────────

    @Test
    void 탈퇴하면_본인의_채팅방_목록에서_해당_방이_즉시_사라진다() {
        // given: withdrawer와 other가 1:1로 대화 중인 방
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);

        // when: withdrawer가 탈퇴 처리됨 (UserServiceImpl.withdrawUser가 호출하는 것과 동일한 진입점)
        chatService.handleUserWithdrawn(1L);

        // then: 본인 목록 조회에는 이 방이 더 이상 나오지 않는다
        assertThat(chatService.getMyRooms(1L)).isEmpty();
    }

    @Test
    void 재가입만으로는_탈퇴_이전_채팅방이_다시_보이지_않는다() {
        // 이번 작업의 발단이 된 버그: User row는 삭제되지 않고 재가입 시 같은 계정을 재활성화하므로,
        // 참여 상태를 안 바꾸면 재가입 직후 예전 채팅방이 목록에 그대로 나타났었다.
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);

        chatService.handleUserWithdrawn(1L);

        // when: 재가입 (User.reactivate()는 User 필드만 초기화하고 채팅 참여 기록은 건드리지 않음)
        withdrawer.reactivate();

        // then: 아무 것도 안 했는데 채팅방이 다시 보이면 안 된다
        assertThat(chatService.getMyRooms(1L)).isEmpty();
    }

    @Test
    void 탈퇴자_본인은_더이상_그_방의_참여자가_아니라_메시지를_보낼_수_없다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);

        chatService.handleUserWithdrawn(1L);

        // 유효한 토큰이 아직 살아있어 요청 자체는 들어오더라도, 참여자 상태가 LEFT라 거부되어야 한다.
        assertThatThrownBy(() -> chatService.saveMessage(100L, 1L, "나 아직 안 나갔어"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_CHAT_PARTICIPANT);
    }

    // ── 2) 상대방: 방/이력은 유지, 전송만 차단 ──────────────────────────────────

    @Test
    void 탈퇴해도_상대방의_채팅방_목록에는_그대로_남는다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);

        chatService.handleUserWithdrawn(1L);

        List<ChatRoomResponseDto> rooms = chatService.getMyRooms(2L);
        assertThat(rooms).hasSize(1);
        assertThat(rooms.get(0).getId()).isEqualTo(100L);
    }

    @Test
    void 탈퇴해도_상대방은_기존_대화_전체를_그대로_조회할_수_있다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);
        seedMessage(room, withdrawer, "안녕");
        seedMessage(room, other, "반가워");

        chatService.handleUserWithdrawn(1L);

        ChatMessagesResponseDto result = chatService.getMessages(100L, 2L, Pageable.unpaged());
        List<String> contents = result.getMessages().getContent().stream()
                .map(ChatMessageDto::getContent).toList();

        // 탈퇴 이전 대화 2건 + 탈퇴 시스템 메시지까지, 상대방에게는 아무것도 가려지지 않는다
        assertThat(contents).contains("안녕", "반가워");
    }

    @Test
    void 탈퇴하면_1대1_채팅방에_탈퇴_시스템_메시지가_남고_상대방에게_브로드캐스트된다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);

        chatService.handleUserWithdrawn(1L);

        assertThat(messageTable).anyMatch(m ->
                m.getType() == MessageType.SYSTEM_WITHDRAWN && m.getContent().contains("탈퇴자"));
        verify(messagingTemplate).convertAndSend(eq("/sub/chat/room/100"), any(Object.class));
    }

    @Test
    void 상대방이_탈퇴한_사람에게_메시지를_보내려_하면_탈퇴_사유로_정확히_차단된다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);

        // 실제 탈퇴 흐름과 동일하게: 채팅 처리 → User.withdraw()로 상태 전환
        chatService.handleUserWithdrawn(1L);
        withdrawer.withdraw();

        // 차단 자체는 이미 기존 로직(assertOtherParticipantNotWithdrawn)이 하고 있었지만,
        // 이번에 그 체크가 "ACTIVE 참여자만" 보도록 바뀌면 안 되는 걸 확인하는 회귀 테스트이기도 하다.
        // (참여자 status를 LEFT로 바꾸는 변경과 맞물려 자칫 OTHER_USER_LEFT로 뒤바뀔 수 있었음)
        assertThatThrownBy(() -> chatService.saveMessage(100L, 2L, "아직 거기 있어?"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.OTHER_USER_WITHDRAWN);
    }

    // ── 3) 재가입 후 대화 재개: 본인에게는 이전 이력이 감춰지고, 상대방에게는 그대로 ───────

    @Test
    void 재가입후_대화를_재개해도_재가입한_본인에게는_탈퇴_이전_이력이_보이지_않는다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        ChatParticipant myParticipant = participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);
        seedMessage(room, withdrawer, "탈퇴전_대화");

        chatService.handleUserWithdrawn(1L);
        withdrawer.reactivate();

        // "같은 상대와 대화 재개"의 핵심 효과만 재현한다: startDirectChat()이 내부적으로 호출하는
        // 것과 동일한 rejoin(). startDirectChat 자체(EntityManager/TransactionTemplate로 방을
        // 찾고 만드는 부분)는 이번 변경과 무관해 여기서 다시 검증하지 않는다.
        myParticipant.rejoin();

        ChatMessagesResponseDto result = chatService.getMessages(100L, 1L, Pageable.unpaged());
        List<String> contents = result.getMessages().getContent().stream()
                .map(ChatMessageDto::getContent).toList();

        assertThat(contents).doesNotContain("탈퇴전_대화");
    }

    @Test
    void 재가입후_대화를_재개해도_상대방에게는_탈퇴_이전_이력이_그대로_보인다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        ChatParticipant myParticipant = participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);
        seedMessage(room, withdrawer, "탈퇴전_대화");

        chatService.handleUserWithdrawn(1L);
        withdrawer.reactivate();
        myParticipant.rejoin();

        ChatMessagesResponseDto result = chatService.getMessages(100L, 2L, Pageable.unpaged());
        List<String> contents = result.getMessages().getContent().stream()
                .map(ChatMessageDto::getContent).toList();

        assertThat(contents).contains("탈퇴전_대화");
    }

    @Test
    void 재가입후_목록_미리보기에는_탈퇴_이전_마지막_메시지가_노출되지_않는다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        ChatParticipant myParticipant = participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);
        seedMessage(room, withdrawer, "탈퇴전_마지막_메시지");

        chatService.handleUserWithdrawn(1L);
        withdrawer.reactivate();
        myParticipant.rejoin();

        // 재개 직후에는 새 메시지가 아직 없으므로, 목록의 미리보기는 "메시지 없음" 상태여야 한다.
        // (신규 채팅방 생성 직후와 동일한, 프론트가 이미 처리하고 있어야 하는 상태)
        List<ChatRoomResponseDto> rooms = chatService.getMyRooms(1L);
        assertThat(rooms).hasSize(1);
        assertThat(rooms.get(0).getLastMessageContent()).isNull();
        assertThat(rooms.get(0).getUnreadCount()).isZero();
    }

    @Test
    void 상대방의_목록_미리보기는_탈퇴로_인해_비워지지_않는다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);
        seedMessage(room, withdrawer, "탈퇴전_마지막_메시지");

        List<ChatRoomResponseDto> before = chatService.getMyRooms(2L);
        assertThat(before.get(0).getLastMessageContent()).isEqualTo("탈퇴전_마지막_메시지");

        chatService.handleUserWithdrawn(1L);

        // 탈퇴 시스템 메시지도 실제 Message row라서 시간상 새 마지막 메시지가 되는 게 맞다
        // (카카오톡/라인의 "OO님이 나갔습니다" 미리보기와 동일한 정상 동작). 재가입 유저 쪽처럼
        // messageVisibleFrom 커트라인에 걸려 미리보기 자체가 null로 통째 비워지지는 않아야 한다.
        List<ChatRoomResponseDto> after = chatService.getMyRooms(2L);
        assertThat(after.get(0).getLastMessageContent()).isNotNull();
        assertThat(after.get(0).getUnreadCount()).isEqualTo(2); // 탈퇴전 메시지 + 탈퇴 시스템 메시지 모두 안읽음 집계
    }

    // ── 4) 범위 확인: GROUP 채팅방은 이번 변경의 영향을 받지 않는다 ───────────────

    @Test
    void GROUP_채팅방_참여자는_탈퇴_처리로_인해_상태가_바뀌지_않는다() {
        User withdrawer = user(1L, "탈퇴자");
        ChatRoom groupRoom = room(200L, ChatRoomType.GROUP);
        ChatParticipant participant = participant(groupRoom, withdrawer, ParticipantStatus.ACTIVE);

        chatService.handleUserWithdrawn(1L);

        // DIRECT만 처리 대상이므로, GROUP 참여자는 상태도 커트라인도 그대로여야 한다
        assertThat(participant.getStatus()).isEqualTo(ParticipantStatus.ACTIVE);
        assertThat(participant.getMessageVisibleFrom()).isNull();
        assertThat(messageTable).isEmpty();
    }

    // ── 5) otherCompanionId는 "보는 사람" 기준으로 계산돼야 한다 ──────────────────
    // room.post는 항상 그 글을 올린 host 소유라, host 본인이 자기 방을 보면 그건 "내 글"이지
    // "상대방 글"이 아니다. 이전엔 이 구분 없이 room.post.getId()를 무조건 내려줘서, host가
    // 자기 방 목록/상세를 열면 자기 자신의 동행글 id가 "상대방 동행글 id" 자리에 노출됐었다.

    private CompanionPost companionPost(long id, User owner) {
        // 동행글은 공연의 일정 하나를 관람일로 가진다 - 이 테스트는 관람일과 상관없어 하루짜리 공연으로 둔다
        Concert concert = Concert.builder().title("공연").category(ConcertCategory.STAGE).build();
        ReflectionTestUtils.setField(concert, "id", 1L);
        ConcertFixtures.withScheduleIds(ConcertFixtures.scheduled(concert, LocalDate.now().plusYears(1)));
        CompanionPost post = CompanionPost.builder().user(owner).concert(concert)
                .schedule(ConcertFixtures.day(concert, 1)).build();
        ReflectionTestUtils.setField(post, "id", id);
        return post;
    }

    @Test
    void 목록에서_host_본인이_보면_otherCompanionId가_비어있다() {
        User host = user(1L, "host");
        User applicant = user(2L, "신청자");
        CompanionPost post = companionPost(50L, host);
        ChatRoom room = ChatRoom.builder().type(ChatRoomType.DIRECT).build();
        ReflectionTestUtils.setField(room, "id", 100L);
        room.assignPost(post);
        participant(room, host, ParticipantStatus.ACTIVE);
        participant(room, applicant, ParticipantStatus.ACTIVE);

        List<ChatRoomResponseDto> hostView = chatService.getMyRooms(1L);
        assertThat(hostView.get(0).getOtherCompanionId()).isNull();
    }

    @Test
    void 목록에서_신청자가_보면_host의_동행글_id가_그대로_내려온다() {
        User host = user(1L, "host");
        User applicant = user(2L, "신청자");
        CompanionPost post = companionPost(50L, host);
        ChatRoom room = ChatRoom.builder().type(ChatRoomType.DIRECT).build();
        ReflectionTestUtils.setField(room, "id", 100L);
        room.assignPost(post);
        participant(room, host, ParticipantStatus.ACTIVE);
        participant(room, applicant, ParticipantStatus.ACTIVE);

        List<ChatRoomResponseDto> applicantView = chatService.getMyRooms(2L);
        assertThat(applicantView.get(0).getOtherCompanionId()).isEqualTo(50L);
    }

    @Test
    void 메시지_상세조회에서도_host_본인이_보면_otherCompanionId가_비어있다() {
        User host = user(1L, "host");
        User applicant = user(2L, "신청자");
        CompanionPost post = companionPost(50L, host);
        ChatRoom room = ChatRoom.builder().type(ChatRoomType.DIRECT).build();
        ReflectionTestUtils.setField(room, "id", 100L);
        room.assignPost(post);
        participant(room, host, ParticipantStatus.ACTIVE);
        participant(room, applicant, ParticipantStatus.ACTIVE);

        ChatMessagesResponseDto hostView = chatService.getMessages(100L, 1L, Pageable.unpaged());
        assertThat(hostView.getOtherCompanionId()).isNull();
    }

    // ── 6) 탈퇴 후 재입장 시, 상대방 쪽 이력도 조용히 리셋된다 (PM 요청 사항) ──────────

    private StartDirectChatRequestDto startDirectChatRequest(long targetUserId) {
        StartDirectChatRequestDto request = new StartDirectChatRequestDto();
        ReflectionTestUtils.setField(request, "targetUserId", targetUserId);
        return request;
    }

    @Test
    void 탈퇴_후_재입장하면_상대방_참여row에도_커트라인이_찍힌다() {
        User withdrawer = user(1L, "탈퇴자");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, withdrawer, ParticipantStatus.ACTIVE);
        ChatParticipant otherParticipant = participant(room, other, ParticipantStatus.ACTIVE);
        seedMessage(room, withdrawer, "탈퇴전_대화");

        chatService.handleUserWithdrawn(1L);
        withdrawer.reactivate();

        // 재가입한 본인이 같은 상대에게 다시 채팅을 걸어 재입장을 트리거
        chatService.startDirectChat(1L, startDirectChatRequest(2L));

        // 상대(B)도 이 시점 이후 것만 보이게 커트라인이 새로 찍혀야 한다
        assertThat(otherParticipant.getMessageVisibleFrom()).isNotNull();

        // 실제로 B가 조회하면 탈퇴전 대화도, 재입장 시스템 메시지도 안 보여야 한다
        List<String> visibleToOther = chatService.getMessages(100L, 2L, Pageable.unpaged())
                .getMessages().getContent().stream().map(ChatMessageDto::getContent).toList();
        assertThat(visibleToOther).isEmpty();
    }

    @Test
    void 일반적으로_나갔다가_재입장하면_상대방_이력은_그대로_유지된다() {
        User leaver = user(1L, "나간사람");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        // 탈퇴가 아니라 그냥 나간 상태를 재현: status만 LEFT, messageVisibleFrom은 null
        participant(room, leaver, ParticipantStatus.LEFT);
        ChatParticipant otherParticipant = participant(room, other, ParticipantStatus.ACTIVE);
        seedMessage(room, leaver, "나가기전_대화");

        chatService.startDirectChat(1L, startDirectChatRequest(2L));

        // 탈퇴로 인한 재입장이 아니므로 상대방 커트라인은 안 건드려야 한다
        assertThat(otherParticipant.getMessageVisibleFrom()).isNull();
        List<String> visibleToOther = chatService.getMessages(100L, 2L, Pageable.unpaged())
                .getMessages().getContent().stream().map(ChatMessageDto::getContent).toList();
        assertThat(visibleToOther).contains("나가기전_대화");
    }

    // ── 이미지 여러 장 전송: 1~5장, 장마다 메시지 1개, 한 번에 보낸 것끼리 같은 묶음 id ──────────

    private void imageChatRoom() {
        User sender = user(1L, "보낸사람");
        User other = user(2L, "상대방");
        ChatRoom room = room(100L, ChatRoomType.DIRECT);
        participant(room, sender, ParticipantStatus.ACTIVE);
        participant(room, other, ParticipantStatus.ACTIVE);
        when(em.getReference(ChatRoom.class, 100L)).thenReturn(room);
        when(em.getReference(User.class, 1L)).thenReturn(sender);
        AtomicLong uploaded = new AtomicLong();
        when(s3StorageService.uploadPrivate(any(), anyLong(), any()))
                .thenAnswer(inv -> "chat/100/1/img-" + uploaded.incrementAndGet());
        when(s3StorageService.generatePresignedGetUrl(any(), any()))
                .thenAnswer(inv -> "https://signed/" + inv.getArgument(0, String.class));
    }

    private List<MultipartFile> images(int count) {
        List<MultipartFile> files = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            files.add(new MockMultipartFile("images", "photo" + i + ".png", "image/png", new byte[]{1}));
        }
        return files;
    }

    @Test
    void 이미지_세_장을_보내면_보낸_순서대로_IMAGE_메시지_세_개가_같은_묶음으로_저장되고_전송된다() {
        imageChatRoom();

        List<ChatMessageDto> result = chatService.saveImageMessages(100L, 1L, images(3));

        assertThat(result).hasSize(3);
        assertThat(result).extracting(ChatMessageDto::getType).containsOnly(ChatMessageDto.MessageType.IMAGE);
        assertThat(result).extracting(ChatMessageDto::getContent).containsExactly(
                "https://signed/chat/100/1/img-1", "https://signed/chat/100/1/img-2", "https://signed/chat/100/1/img-3");
        assertThat(result).extracting(ChatMessageDto::getImageGroupId).doesNotContainNull().containsOnly(result.get(0).getImageGroupId());
        assertThat(messageTable).hasSize(3).allMatch(m -> m.getType() == MessageType.IMAGE);
        verify(messagingTemplate, times(3)).convertAndSend(eq("/sub/chat/room/100"), any(Object.class));
    }

    @Test
    void 따로_보낸_두_묶음은_묶음_id가_다르다() {
        imageChatRoom();

        String first = chatService.saveImageMessages(100L, 1L, images(2)).get(0).getImageGroupId();
        String second = chatService.saveImageMessages(100L, 1L, images(1)).get(0).getImageGroupId();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void 이미지는_다섯_장까지_보낼_수_있다() {
        imageChatRoom();

        assertThat(chatService.saveImageMessages(100L, 1L, images(5))).hasSize(5);
    }

    @Test
    void 이미지가_없거나_여섯_장_이상이면_거부되고_아무것도_올리거나_저장하지_않는다() {
        imageChatRoom();

        for (List<MultipartFile> files : List.of(images(0), images(6))) {
            assertThatThrownBy(() -> chatService.saveImageMessages(100L, 1L, files))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.CHAT_IMAGE_COUNT_INVALID);
        }
        verify(s3StorageService, never()).uploadPrivate(any(), anyLong(), any());
        assertThat(messageTable).isEmpty();
        verify(messagingTemplate, never()).convertAndSend(any(String.class), any(Object.class));
    }

    @Test
    void 중간_이미지_업로드가_실패하면_메시지가_하나도_저장되지_않고_전송도_되지_않는다() {
        imageChatRoom();
        when(s3StorageService.uploadPrivate(any(), anyLong(), any()))
                .thenReturn("chat/100/1/img-1")
                .thenThrow(new BusinessException(ErrorCode.FILE_UPLOAD_FAILED));

        assertThatThrownBy(() -> chatService.saveImageMessages(100L, 1L, images(3)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.FILE_UPLOAD_FAILED);
        assertThat(messageTable).isEmpty();
        verify(messagingTemplate, never()).convertAndSend(any(String.class), any(Object.class));
    }

    @Test
    void 참여자가_아니면_이미지를_보낼_수_없다() {
        imageChatRoom();
        user(3L, "외부인");

        assertThatThrownBy(() -> chatService.saveImageMessages(100L, 3L, images(1)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_CHAT_PARTICIPANT);
        verify(s3StorageService, never()).uploadPrivate(any(), anyLong(), any());
    }

    @Test
    void 차단_관계인_방에는_이미지를_보낼_수_없다() {
        imageChatRoom();
        when(blockRepository.existsBlockBetween(eq(1L), any())).thenReturn(true);

        assertThatThrownBy(() -> chatService.saveImageMessages(100L, 1L, images(1)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.BLOCKED_USER);
        verify(s3StorageService, never()).uploadPrivate(any(), anyLong(), any());
    }

    @Test
    void 메시지_목록에서_이미지는_묶음_id가_오고_텍스트는_null이다() {
        imageChatRoom();
        seedMessage(room(100L, ChatRoomType.DIRECT), userTable.get(1L), "텍스트");
        String groupId = chatService.saveImageMessages(100L, 1L, images(2)).get(0).getImageGroupId();

        List<ChatMessageDto> messages = chatService.getMessages(100L, 2L, Pageable.unpaged()).getMessages().getContent();

        assertThat(messages).filteredOn(m -> m.getType() == ChatMessageDto.MessageType.IMAGE)
                .hasSize(2).extracting(ChatMessageDto::getImageGroupId).containsOnly(groupId);
        assertThat(messages).filteredOn(m -> m.getType() == ChatMessageDto.MessageType.TALK)
                .singleElement().extracting(ChatMessageDto::getImageGroupId).isNull();
    }
}
