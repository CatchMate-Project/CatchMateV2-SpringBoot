package com.back.catchmate.global.config.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.back.catchmate.global.config.security.StompAuthChannelInterceptor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;

class WebSocketConfigTest {
    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withUserConfiguration(WebSocketConfig.class)
            .withBean(StompAuthChannelInterceptor.class, () -> mock(StompAuthChannelInterceptor.class))
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withPropertyValues("cors.allowed-origins=http://localhost:3000");

    @Test
    @DisplayName("브로커의 구독 캐시 한도를 Spring 기본값(1,024)보다 크게 잡는다")
    void appliesSubscriptionCacheLimitToBroker() {
        // when & then
        contextRunner.run(context -> {
            SimpleBrokerMessageHandler broker = context.getBean(SimpleBrokerMessageHandler.class);
            DefaultSubscriptionRegistry registry = (DefaultSubscriptionRegistry) broker.getSubscriptionRegistry();
            assertThat(registry.getCacheLimit()).isEqualTo(10_000);
        });
    }
}
