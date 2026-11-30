package com.loop.loop_backend.User.repository;

import com.loop.loop_backend.User.domain.MarketingConsentHistory;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MarketingConsentHistoryRepository extends JpaRepository<MarketingConsentHistory, Long> {
}
