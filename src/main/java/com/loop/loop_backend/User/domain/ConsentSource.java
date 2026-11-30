package com.loop.loop_backend.User.domain;

/** 수신 동의가 바뀐 경로 */
public enum ConsentSource {
    // 알림 설정 화면 (메일 하단 수신거부 링크도 지금은 이 화면으로 연결)
    SETTINGS,
    // 회원 탈퇴로 자동 철회
    WITHDRAWAL,
    // 이력 기능 이전부터 켜져 있던 유저. 배포 때 SQL로 한 번 채운다 (실제 동의 시각 모름)
    LEGACY
}
