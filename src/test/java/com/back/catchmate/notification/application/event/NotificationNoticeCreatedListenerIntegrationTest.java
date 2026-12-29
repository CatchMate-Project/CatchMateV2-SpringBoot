package com.back.catchmate.notification.application.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willCallRealMethod;

import com.back.catchmate.global.config.data.JpaAuditingConfig;
import com.back.catchmate.global.config.data.QuerydslConfig;
import com.back.catchmate.notice.application.NoticeCommandService;
import com.back.catchmate.notice.application.dto.command.NoticeCreateCommand;
import com.back.catchmate.notice.infrastructure.NoticeRepositoryImpl;
import com.back.catchmate.notification.application.NoticeNotificationService;
import com.back.catchmate.notification.application.OutboxWriter;
import com.back.catchmate.notification.domain.RealtimeNotificationPublisher;
import com.back.catchmate.notification.infrastructure.NotificationOutboxRepositoryImpl;
import com.back.catchmate.notification.infrastructure.NotificationRepositoryImpl;
import com.back.catchmate.user.application.UserQueryApi;
import com.back.catchmate.user.infrastructure.BlockRepositoryImpl;
import com.back.catchmate.user.infrastructure.UserRepositoryImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

// 묶음으로 나눠 저장해도 공지와 알림이 한 트랜잭션으로 묶이는지는 실제 커밋·롤백으로만 확인할 수 있다.
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ImportAutoConfiguration({JdbcTemplateAutoConfiguration.class, JacksonAutoConfiguration.class})
@Import({
    QuerydslConfig.class,
    JpaAuditingConfig.class,
    NoticeCommandService.class,
    NoticeRepositoryImpl.class,
    UserQueryApi.class,
    UserRepositoryImpl.class,
    BlockRepositoryImpl.class,
    NotificationNoticeCreatedListener.class,
    NoticeNotificationService.class,
    OutboxWriter.class,
    NotificationRepositoryImpl.class,
    NotificationOutboxRepositoryImpl.class
})
@Testcontainers(disabledWithoutDocker = true)
class NotificationNoticeCreatedListenerIntegrationTest {
    // 저장이 여러 묶음으로 나뉘고 마지막 묶음이 다 차지 않는 인원.
    private static final int USERS = 2_500;

    private static final String SEED_SQL =
            """
            INSERT /*+ SET_VAR(cte_max_recursion_depth=10000) */ INTO users
                (club_id, email, provider, provider_id, gender, nick_name, birth_date, profile_image_url,
                 all_alarm, chat_alarm, enroll_alarm, event_alarm, fcm_token, authority, reported)
            WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < ?)
            SELECT 1, 'user@catchmate.com', 'KAKAO', n, 'M', n, '2000-01-01', 'profile.png',
                   'Y', 'Y', 'Y', 'Y', CONCAT('token-', n), 'ROLE_USER', 0
              FROM seq
            """;

    @Container
    @ServiceConnection
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0").withUrlParam("rewriteBatchedStatements", "true");

    @Autowired
    private NoticeCommandService noticeCommandService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private OutboxWriter outboxWriter;

    @MockitoBean
    private RealtimeNotificationPublisher realtimeNotificationPublisher;

    @BeforeEach
    void setUp() {
        for (String table : new String[] {"notifications", "notification_outbox", "notices", "users"}) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
        jdbcTemplate.update(SEED_SQL, USERS);
    }

    @Test
    @DisplayName("여러 묶음으로 나눠 저장해도 수신자마다 알림과 아웃박스가 정확히 하나씩 남는다")
    void savesEveryRecipientOnce() {
        // when
        noticeCommandService.createNotice(1L, new NoticeCreateCommand("점검 안내", "내용"));

        // then
        assertThat(count("SELECT COUNT(*) FROM notifications")).isEqualTo(USERS);
        assertThat(count("SELECT COUNT(DISTINCT user_id) FROM notifications")).isEqualTo(USERS);
        assertThat(count("SELECT COUNT(*) FROM notification_outbox")).isEqualTo(USERS);
        assertThat(count("SELECT COUNT(DISTINCT recipient_id) FROM notification_outbox"))
                .isEqualTo(USERS);
    }

    @Test
    @DisplayName("두 번째 묶음에서 실패하면 공지와 앞 묶음의 알림까지 모두 되돌린다")
    void rollsBackEveryChunkWithNotice() {
        // given
        willCallRealMethod()
                .willThrow(new IllegalStateException("두 번째 묶음 실패"))
                .given(outboxWriter)
                .writeAll(any(), any(), any(), any());

        // when & then
        assertThatThrownBy(() -> noticeCommandService.createNotice(1L, new NoticeCreateCommand("점검 안내", "내용")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(count("SELECT COUNT(*) FROM notices")).isZero();
        assertThat(count("SELECT COUNT(*) FROM notifications")).isZero();
        assertThat(count("SELECT COUNT(*) FROM notification_outbox")).isZero();
    }

    private long count(String sql) {
        Long count = jdbcTemplate.queryForObject(sql, Long.class);
        return count != null ? count : 0L;
    }
}
