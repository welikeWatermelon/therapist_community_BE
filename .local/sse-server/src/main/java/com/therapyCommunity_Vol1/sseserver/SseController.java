package com.therapyCommunity_Vol1.sseserver;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.ReactiveRedisMessageListenerContainer;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

@RestController
public class SseController {

    private static final Logger log = LoggerFactory.getLogger(SseController.class);

    private final ReactiveRedisMessageListenerContainer listenerContainer;
    private final MeterRegistry meterRegistry;
    private final int heartbeatSeconds;
    private final AtomicInteger activeConnections = new AtomicInteger(0);

    public SseController(
            ReactiveRedisMessageListenerContainer listenerContainer,
            MeterRegistry meterRegistry,
            @Value("${notification.sse.heartbeat-seconds:30}") int heartbeatSeconds
    ) {
        this.listenerContainer = listenerContainer;
        this.meterRegistry = meterRegistry;
        this.heartbeatSeconds = heartbeatSeconds;
    }

    @PostConstruct
    void initMetrics() {
        Gauge.builder("sse.active.connections", activeConnections, AtomicInteger::get)
                .description("현재 활성 SSE 연결 수")
                .register(meterRegistry);
    }

    @GetMapping(value = "/subscribe", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> subscribe(ServerWebExchange exchange) {
        Long userId = exchange.getAttribute("userId");

        ServerSentEvent<String> connectEvent = ServerSentEvent.<String>builder()
                .event("connect")
                .data("connected")
                .build();

        Flux<ServerSentEvent<String>> heartbeatFlux = Flux
                .interval(Duration.ofSeconds(heartbeatSeconds))
                .map(tick -> ServerSentEvent.<String>builder()
                        .comment("heartbeat")
                        .build());

        Flux<ServerSentEvent<String>> redisStream = listenerContainer
                .receive(ChannelTopic.of("sse:notifications:" + userId))
                .map(message -> ServerSentEvent.<String>builder()
                        .event("notification")
                        .data(message.getMessage())
                        .build());

        Flux<ServerSentEvent<String>> mergedStream = Flux.merge(heartbeatFlux, redisStream);

        return Flux.concat(Flux.just(connectEvent), mergedStream)
                .doOnSubscribe(sub -> {
                    int count = activeConnections.incrementAndGet();
                    log.info("SSE 연결 시작: userId={}, activeConnections={}", userId, count);
                })
                .doFinally(signal -> {
                    int count = activeConnections.decrementAndGet();
                    log.info("SSE 연결 종료: userId={}, signal={}, activeConnections={}", userId, signal, count);
                });
    }
}
