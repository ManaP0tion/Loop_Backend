package com.loop.loop_backend.CompanionHeart.service;

import com.loop.loop_backend.CompanionHeart.dto.HeartedConcertDetailDto;
import com.loop.loop_backend.CompanionHeart.dto.HeartedConcertListDto;

public interface CompanionHeartService {

    void heartCompanion(Long userId, Long companionId);

    void unheartCompanion(Long userId, Long companionId);

    HeartedConcertListDto getMyHeartedConcerts(Long userId, Integer size);

    HeartedConcertDetailDto getMyHeartedCompanionsByConcert(Long userId, Long concertId);
}