package com.back.catchmate.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;

import com.back.catchmate.notification.domain.AlarmType;
import com.back.catchmate.notification.domain.Notification;
import com.back.catchmate.notification.domain.NotificationPayload;
import com.back.catchmate.notification.domain.NotificationRepository;
import com.back.catchmate.notification.domain.OutboxRecipient;
import com.back.catchmate.notification.domain.RealtimeNotificationPublisher;
import com.back.catchmate.user.application.UserQueryApi;
import com.back.catchmate.user.application.dto.api.EventAlarmRecipientInfo;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NoticeNotificationServiceTest {
    private static final int CHUNK_SIZE = NoticeNotificationService.RECIPIENT_CHUNK_SIZE;

    @Mock
    private UserQueryApi userQueryApi;

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private OutboxWriter outboxWriter;

    @Mock
    private RealtimeNotificationPublisher realtimeNotificationPublisher;

    @Captor
    private ArgumentCaptor<List<Notification>> notifications;

    @InjectMocks
    private NoticeNotificationService service;

    @Test
    @DisplayName("저장: 이벤트 알림을 켠 사람 전원에게 인앱 알림을 배치로 남기고, 토큰이 있는 사람만 아웃박스에 쌓는다")
    void saves() {
        // given
        given(userQueryApi.getEventAlarmRecipientInfos(null, CHUNK_SIZE))
                .willReturn(List.of(new EventAlarmRecipientInfo(1L, "t1"), new EventAlarmRecipientInfo(2L, null)));

        // when
        service.saveOnNoticeCreated(4L, "점검 안내");

        // then
        then(notificationRepository).should().saveAllInBatch(notifications.capture());
        assertThat(notifications.getValue()).extracting(Notification::getUserId).containsExactly(1L, 2L);
        assertThat(notifications.getValue()).allSatisfy(notification -> {
            assertThat(notification.getType()).isEqualTo(AlarmType.EVENT);
            assertThat(notification.getTargetId()).isEqualTo(4L);
        });
        then(outboxWriter)
                .should()
                .writeAll(
                        List.of(new OutboxRecipient(1L, "t1")),
                        "새 공지사항",
                        "점검 안내",
                        NotificationPayload.noticeOutbox(4L));
    }

    @Test
    @DisplayName("저장: 묶음의 마지막 유저 다음부터 이어서 조회하고, 묶음마다 따로 저장한다")
    void savesChunkByChunk() {
        // given
        givenTwoChunks();

        // when
        service.saveOnNoticeCreated(4L, "점검 안내");

        // then
        then(notificationRepository).should(times(2)).saveAllInBatch(notifications.capture());
        assertThat(notifications.getAllValues())
                .extracting(chunk -> chunk.stream().map(Notification::getUserId).toList())
                .containsExactly(List.of(1L, 2L), List.of(5L));
    }

    @Test
    @DisplayName("저장: 대상이 없으면 아무것도 하지 않는다")
    void savesNothingWithoutRecipients() {
        // given
        given(userQueryApi.getEventAlarmRecipientInfos(null, CHUNK_SIZE)).willReturn(List.of());

        // when
        service.saveOnNoticeCreated(4L, "점검 안내");

        // then
        then(notificationRepository).shouldHaveNoInteractions();
        then(outboxWriter).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("발송: 실시간 알림을 묶음마다 보내고, 푸시는 스케줄러 배치에 맡긴다")
    void dispatchesRealtimeOnly() {
        // given
        givenTwoChunks();

        // when
        service.dispatchOnNoticeCreated(4L, "점검 안내");

        // then
        Map<String, String> payload = NotificationPayload.noticeRealtime(4L, "새 공지사항", "점검 안내");
        then(realtimeNotificationPublisher).should().publishAll(List.of(1L, 2L), payload);
        then(realtimeNotificationPublisher).should().publishAll(List.of(5L), payload);
        then(outboxWriter).shouldHaveNoInteractions();
    }

    private void givenTwoChunks() {
        given(userQueryApi.getEventAlarmRecipientInfos(null, CHUNK_SIZE))
                .willReturn(List.of(new EventAlarmRecipientInfo(1L, "t1"), new EventAlarmRecipientInfo(2L, null)));
        given(userQueryApi.getEventAlarmRecipientInfos(2L, CHUNK_SIZE))
                .willReturn(List.of(new EventAlarmRecipientInfo(5L, "t5")));
        given(userQueryApi.getEventAlarmRecipientInfos(5L, CHUNK_SIZE)).willReturn(List.of());
    }
}
