package com.loop.loop_backend.CompanionPost.repository;

import com.loop.loop_backend.Block.domain.Block;
import com.loop.loop_backend.CompanionPost.domain.CompanionActivity;
import com.loop.loop_backend.CompanionPost.domain.CompanionPost;
import com.loop.loop_backend.User.domain.AgeGroup;
import com.loop.loop_backend.User.domain.Gender;
import com.loop.loop_backend.User.domain.Status;
import com.loop.loop_backend.User.domain.User;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.List;

public final class CompanionPostSpecifications {

    private CompanionPostSpecifications() {
    }

    public static Specification<CompanionPost> concertIdEquals(Long concertId) {
        return (root, query, cb) -> cb.equal(root.get("concert").get("id"), concertId);
    }

    /** 관람일(공연 일정) 일치. */
    public static Specification<CompanionPost> scheduleIdEquals(Long scheduleId) {
        return (root, query, cb) -> cb.equal(root.get("schedule").get("id"), scheduleId);
    }

    public static Specification<CompanionPost> hasActivity(CompanionActivity activity) {
        return (root, query, cb) -> cb.isMember(activity, root.get("activities"));
    }

    public static Specification<CompanionPost> doesNotHaveActivity(CompanionActivity activity) {
        return (root, query, cb) -> cb.isNotMember(activity, root.get("activities"));
    }

    public static Specification<CompanionPost> isVisible() {
        return (root, query, cb) -> cb.isTrue(root.get("visible"));
    }

    public static Specification<CompanionPost> userIdNotEquals(Long userId) {
        return (root, query, cb) -> cb.notEqual(root.get("user").get("id"), userId);
    }

    // 작성자가 탈퇴한 프로필은 목록에서 제외
    public static Specification<CompanionPost> authorNotWithdrawn() {
        return (root, query, cb) -> cb.notEqual(root.get("user").get("status"), Status.WITHDRAWN);
    }

    // 나와 작성자 사이에 어느 방향으로든 차단 관계가 있으면 제외
    public static Specification<CompanionPost> hasNoBlockRelationWith(Long userId) {
        return (root, query, cb) -> {
            Subquery<Long> blockSubquery = query.subquery(Long.class);
            Root<Block> blockRoot = blockSubquery.from(Block.class);
            blockSubquery.select(blockRoot.get("id"));
            blockSubquery.where(cb.or(
                    cb.and(
                            cb.equal(blockRoot.get("blocker").get("id"), userId),
                            cb.equal(blockRoot.get("blocked").get("id"), root.get("user").get("id"))
                    ),
                    cb.and(
                            cb.equal(blockRoot.get("blocker").get("id"), root.get("user").get("id")),
                            cb.equal(blockRoot.get("blocked").get("id"), userId)
                    )
            ));
            return cb.not(cb.exists(blockSubquery));
        };
    }

    // sameGenderOnly=true인 프로필은 작성자와 같은 성별의 조회자에게만 노출 (목록 조회 전용, 상세 조회는 그대로 접근 가능)
    public static Specification<CompanionPost> respectsSameGenderOnly(Gender viewerGender) {
        return (root, query, cb) -> {
            Predicate notSameGenderOnly = cb.isFalse(root.get("sameGenderOnly"));
            if (viewerGender == null) {
                return notSameGenderOnly;
            }
            Join<CompanionPost, User> user = root.join("user");
            Predicate sameGenderAsViewer = cb.equal(user.get("gender"), viewerGender);
            return cb.or(notSameGenderOnly, sameGenderAsViewer);
        };
    }

    // 관람일(고른 일정의 날짜)이 지나지 않은 프로필만 (매칭용 목록/카운트 전용, 상세 조회는 별도 처리)
    // cutoff는 ExpiryCutoff.cutoffDate()로 계산한다(관람일 다음날 오전 10시까지는 유효) - 관람일 >= cutoff면 아직 유효.
    // 예전에는 DAY 번호마다 시작일 + n일을 역산해 비교했지만, 이제 관람일이 일정의 날짜라 DB 컬럼 하나로 비교한다.
    public static Specification<CompanionPost> watchDayNotExpired(LocalDate cutoff) {
        return (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("schedule").get("date"), cutoff);
    }

    // 조회자가 선택한 작성자 성별 필터 (null이면 필터 없음)
    public static Specification<CompanionPost> authorGenderEquals(Gender gender) {
        if (gender == null) {
            return null;
        }
        return (root, query, cb) -> {
            Join<CompanionPost, User> user = root.join("user");
            return cb.equal(user.get("gender"), gender);
        };
    }

    public static Specification<CompanionPost> ageGroupIn(List<AgeGroup> ageGroups) {
        if (ageGroups == null || ageGroups.isEmpty() || ageGroups.contains(AgeGroup.ANY)) {
            return null;
        }
        return (root, query, cb) -> {
            Join<CompanionPost, User> user = root.join("user");
            LocalDate today = LocalDate.now();

            Predicate[] rangePredicates = ageGroups.stream()
                    .map(group -> {
                        // birthDate <= today.minusYears(minAge) : 최소 minAge살 이상
                        Predicate atLeastMinAge = cb.lessThanOrEqualTo(
                                user.get("birthDate"), today.minusYears(group.getMinAge()));

                        if (group.getMaxAge() == null) {
                            return atLeastMinAge;
                        }
                        // birthDate > today.minusYears(maxAge + 1) : maxAge살 이하
                        Predicate atMostMaxAge = cb.greaterThan(
                                user.get("birthDate"), today.minusYears(group.getMaxAge() + 1));
                        return cb.and(atLeastMinAge, atMostMaxAge);
                    })
                    .toArray(Predicate[]::new);

            return cb.or(rangePredicates);
        };
    }
}