package com.back.catchmate.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.catchmate.global.config.data.JpaAuditingConfig;
import com.back.catchmate.global.config.data.QuerydslConfig;
import com.back.catchmate.notification.domain.RealtimeNotificationPublisher;
import com.back.catchmate.notification.infrastructure.NotificationOutboxRepositoryImpl;
import com.back.catchmate.notification.infrastructure.NotificationRepositoryImpl;
import com.back.catchmate.user.application.UserQueryApi;
import com.back.catchmate.user.infrastructure.BlockRepositoryImpl;
import com.back.catchmate.user.infrastructure.UserRepositoryImpl;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

// 공지 수신자 수에 따라 적재·발송이 힙 512MB(Gradle 테스트 기본값이자 운영 기본값) 안에서 끝나는지 잰다.
// 앞선 측정의 힙 상태가 섞이지 않게 실행 한 번에 인원 하나만 잰다: BENCH_USERS=90000 ./gradlew benchTest --tests '*NoticeFanoutHeap*'
@Tag("bench")
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ImportAutoConfiguration({JdbcTemplateAutoConfiguration.class, JacksonAutoConfiguration.class})
@Import({
    QuerydslConfig.class,
    JpaAuditingConfig.class,
    UserRepositoryImpl.class,
    BlockRepositoryImpl.class,
    UserQueryApi.class,
    NotificationRepositoryImpl.class,
    NotificationOutboxRepositoryImpl.class,
    OutboxWriter.class,
    NoticeNotificationService.class,
    NoticeFanoutHeapBenchTest.PublisherConfig.class
})
@Testcontainers(disabledWithoutDocker = true)
class NoticeFanoutHeapBenchTest {

    private static final Logger log = LoggerFactory.getLogger(NoticeFanoutHeapBenchTest.class);

    private static final int USERS = Integer.parseInt(System.getenv().getOrDefault("BENCH_USERS", "80000"));
    private static final AtomicLong PUBLISHED = new AtomicLong();

    // FCM 토큰은 실제와 비슷한 142자로 채운다. 짧으면 수신자당 메모리가 실제보다 작게 나온다.
    private static final String SEED_SQL =
            """
            INSERT /*+ SET_VAR(cte_max_recursion_depth=10000000) */ INTO users
                (club_id, email, provider, provider_id, gender, nick_name, birth_date, watch_style, profile_image_url,
                 all_alarm, chat_alarm, enroll_alarm, event_alarm, fcm_token, authority, reported, created_at, modified_at)
            WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < ?)
            SELECT 1, CONCAT('user', n, '@catchmate.com'), 'KAKAO', CONCAT('KAKAO_', n), 'M', CONCAT('user', n),
                   '2000-01-01', '응원형', 'https://example.com/profile.png', 'Y', 'Y', 'Y', 'Y',
                   RPAD(CONCAT('token', n, ':'), 142, SHA2(n, 512)), 'ROLE_USER', 0, NOW(6), NOW(6)
              FROM seq
            """;

    @Container
    @ServiceConnection
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0").withUrlParam("rewriteBatchedStatements", "true");

    // Redis 전송은 빼고 수신자 수만 센다. 재려는 것은 수신자를 모으는 쪽의 메모리다.
    @TestConfiguration
    static class PublisherConfig {
        @Bean
        RealtimeNotificationPublisher realtimeNotificationPublisher() {
            return new RealtimeNotificationPublisher() {
                @Override
                public void publish(Long userId, Map<String, String> data) {
                    PUBLISHED.incrementAndGet();
                }

                @Override
                public void publishAll(List<Long> userIds, Map<String, String> data) {
                    PUBLISHED.addAndGet(userIds.size());
                }
            };
        }
    }

    @Autowired
    private NoticeNotificationService noticeNotificationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void measuresFanout() {
        jdbcTemplate.update(SEED_SQL, USERS);

        boolean isSaved = measure("save", () -> noticeNotificationService.saveOnNoticeCreated(1L, "서비스 점검 안내"));
        boolean isDispatched =
                measure("dispatch", () -> noticeNotificationService.dispatchOnNoticeCreated(1L, "서비스 점검 안내"));

        // 메모리가 부족해도 일부만 저장된 상태는 없어야 한다.
        long expected = isSaved ? USERS : 0;
        assertThat(count("notifications")).isEqualTo(expected);
        assertThat(count("notification_outbox")).isEqualTo(expected);
        assertThat(PUBLISHED.get()).isEqualTo(isDispatched ? USERS : 0);
    }

    // 시작·끝을 JVM 가동 시각으로 남겨 GC 로그(uptime)와 구간을 맞출 수 있게 한다.
    private boolean measure(String phase, Runnable action) {
        System.gc();
        long usedBefore =
                Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        long startedAt = ManagementFactory.getRuntimeMXBean().getUptime();
        boolean isCompleted = true;
        try {
            action.run();
        } catch (OutOfMemoryError e) {
            isCompleted = false;
        }
        long endedAt = ManagementFactory.getRuntimeMXBean().getUptime();
        log.info(
                "BENCH 공지 phase={}, users={}, completed={}, elapsedMs={}, baselineMb={}, startMs={}, endMs={}",
                phase,
                USERS,
                isCompleted,
                endedAt - startedAt,
                usedBefore / 1024 / 1024,
                startedAt,
                endedAt);
        return isCompleted;
    }

    private long count(String table) {
        return Objects.requireNonNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
    }
}
