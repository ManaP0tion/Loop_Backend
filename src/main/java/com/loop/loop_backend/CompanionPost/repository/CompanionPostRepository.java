package com.loop.loop_backend.CompanionPost.repository;

import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.User.domain.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CompanionPostRepository extends JpaRepository<CompanionPost, Long>,
        JpaSpecificationExecutor<CompanionPost> {

    // 한 사람은 관람일(공연 일정)마다 프로필 하나(uq_companion_user_schedule)
    boolean existsByUserAndSchedule_Id(User user, Long scheduleId);

    // 마이페이지 목록에서 관람일 만료 여부(일정 날짜) 판단에 쓰이므로 함께 로딩
    @EntityGraph(attributePaths = {"concert", "schedule"})
    List<CompanionPost> findAllByUser(User user);

    Optional<CompanionPost> findByUser_IdAndSchedule_Id(Long userId, Long scheduleId);

    // 동행 모집 중인 공연 목록의 '내 프로필 등록 여부': 여러 공연의 내 프로필을 한 번에. 관람일 만료 판단에 일정이 필요해 함께 로딩
    @EntityGraph(attributePaths = {"concert", "schedule"})
    List<CompanionPost> findAllByUser_IdAndConcert_IdIn(Long userId, Collection<Long> concertIds);

    // 일정 삭제 보호(ConcertScheduleGuard): 지울 일정을 관람일로 고른 글이 있는지
    boolean existsBySchedule_IdIn(Collection<Long> scheduleIds);

    // 공연 전체 삭제(ConcertDeletionService): 일정보다 먼저 지운다. 하트·활동은 DB CASCADE, 채팅방의 글 연결은 DB가 NULL로 끊는다
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CompanionPost p where p.concert.id = :concertId")
    int deleteAllByConcertId(@Param("concertId") Long concertId);

    void deleteAllByUser(User user);

    //concert 조회시 해당 콘서트에 등록된 동행 수
    long countByConcert_Id(Long concertId);

    long countByCreatedAtAfter(java.time.LocalDateTime cutoff); // 대시보드: 주간 새 동행글
}