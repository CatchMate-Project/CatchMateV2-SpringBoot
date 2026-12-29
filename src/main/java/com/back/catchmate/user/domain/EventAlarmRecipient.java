package com.back.catchmate.user.domain;

// 이벤트 알림을 켠 유저 전체를 훑는 조회용. 엔티티로 읽으면 한 트랜잭션 동안 영속성 컨텍스트에 전원이 쌓인다.
public record EventAlarmRecipient(Long userId, String fcmToken) {}
