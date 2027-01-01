package com.loop.loop_backend.Concert.service;

import com.loop.loop_backend.Chat.domain.ChatRoom;
import com.loop.loop_backend.Chat.domain.ChatRoomType;
import com.loop.loop_backend.Chat.repository.ChatRoomRepository;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.CompanionPost.repository.CompanionPostRepository;
import com.loop.loop_backend.Concert.domain.Concert;
import com.loop.loop_backend.Concert.domain.ConcertCategory;
import com.loop.loop_backend.Concert.repository.ConcertRepository;
import com.loop.loop_backend.ConcertImport.domain.ConcertImport;
import com.loop.loop_backend.ConcertImport.domain.ImportStatus;
import com.loop.loop_backend.ConcertImport.repository.ConcertImportRepository;
import com.loop.loop_backend.Performance.repository.PerformanceRepository;
import com.loop.loop_backend.User.domain.AuthProvider;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import com.loop.loop_backend.User.repository.UserRepository;
import com.loop.loop_backend.common.exception.BusinessException;
import com.loop.loop_backend.common.exception.ErrorCode;
import com.loop.loop_backend.support.ConcertFixtures;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.LocalDate;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 공통 공연 삭제 요구사항(어드민 공연 삭제·아티스트 삭제 공통):
// - 공연과 함께 일정·동행글이 지워진다(일정을 참조하는 동행글을 먼저 지운다 - MySQL 검증은 ConcertScheduleReferenceMySqlTest).
// - 그 공연을 만든 수집 공연(대기열 행)은 삭제됨으로 바뀌고 공연 참조가 비워진다. 대기열 행 없이 직접 만든 공연도 지울 수 있다.
// - 채팅방은 남기되 지워진 공연 id와 동행글 연결을 비운다.
// - 없는 공연은 404.
@DataJpaTest
class ConcertDeletionServiceTest {

    @Autowired private ConcertRepository concertRepository;
    @Autowired private CompanionPostRepository companionPostRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ConcertImportRepository concertImportRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager em;

    private ConcertDeletionService service;

    @BeforeEach
    void setUp() {
        service = new ConcertDeletionService(concertRepository, companionPostRepository, performanceRepository,
                chatRoomRepository, concertImportRepository);
    }

    private Concert concert() {
        return concertRepository.save(ConcertFixtures.scheduled(Concert.builder().title("YUURI LIVE")
                .category(ConcertCategory.STAGE).build(), LocalDate.now().plusMonths(1)));
    }

    private User user() {
        User user = User.builder().authProvider(AuthProvider.KAKAO).providerId("del").status(Status.ACTIVE)
                .onboardingCompleted(true).build();
        user.completeOnboarding("del", LocalDate.of(2000, 1, 1), Gender.FEMALE);
        return userRepository.save(user);
    }

    private long rows(String sql) {
        return ((Number) em.createNativeQuery(sql).getSingleResult()).longValue();
    }

    @Test
    void 공연을_지우면_일정_동행글이_함께_지워지고_수집_공연은_삭제됨이_되며_채팅방은_연결만_비워진다() {
        Concert concert = concert();
        CompanionPost post = companionPostRepository.save(CompanionPost.builder().user(user()).concert(concert)
                .schedule(ConcertFixtures.day(concert, 1)).activities(Set.of(CompanionActivity.MEAL)).build());
        ChatRoom room = chatRoomRepository.save(ChatRoom.builder().type(ChatRoomType.DIRECT).post(post)
                .concertId(concert.getId()).build());
        ConcertImport imported = ConcertImport.builder().kopisId("PF1").title("YUURI LIVE")
                .suggestedCategory(ConcertCategory.STAGE).build();
        imported.markApproved(concert.getId());
        concertImportRepository.save(imported);
        em.flush();
        em.clear();

        service.delete(concert.getId());
        em.flush();
        em.clear();

        assertThat(concertRepository.existsById(concert.getId())).isFalse();
        assertThat(rows("SELECT COUNT(*) FROM concert_schedules")).isZero();
        assertThat(rows("SELECT COUNT(*) FROM companion_posts")).isZero();
        ChatRoom kept = chatRoomRepository.findById(room.getId()).orElseThrow();
        assertThat(kept.getConcertId()).isNull();
        assertThat(kept.getPost()).isNull();
        ConcertImport marked = concertImportRepository.findById(imported.getId()).orElseThrow();
        assertThat(marked.getStatus()).isEqualTo(ImportStatus.DELETED);
        assertThat(marked.getPublishedConcertId()).isNull();
    }

    @Test
    void 대기열_행_없이_직접_만든_공연도_지울_수_있다() {
        Concert concert = concert();
        em.flush();
        em.clear();

        service.delete(concert.getId());

        assertThat(concertRepository.existsById(concert.getId())).isFalse();
    }

    @Test
    void 없는_공연은_404다() {
        assertThatThrownBy(() -> service.delete(999L)).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.CONCERT_NOT_FOUND);
    }
}
