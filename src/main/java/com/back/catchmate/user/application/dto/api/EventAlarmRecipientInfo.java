package com.back.catchmate.user.application.dto.api;

import com.back.catchmate.user.domain.EventAlarmRecipient;

public record EventAlarmRecipientInfo(Long userId, String fcmToken) {

    public static EventAlarmRecipientInfo from(EventAlarmRecipient recipient) {
        return new EventAlarmRecipientInfo(recipient.userId(), recipient.fcmToken());
    }
}
