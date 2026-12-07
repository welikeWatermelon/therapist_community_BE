package com.therapyCommunity_Vol1.backend.notification.event;

import com.therapyCommunity_Vol1.backend.notification.service.NotificationService.SsePayload;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
@ConditionalOnProperty(name = "notification.redis-pubsub.enabled", havingValue = "true", matchIfMissing = true)
public class RedisNotificationPublisher {

    private static final String CHANNEL_PREFIX = "sse:notifications:";

    private final RedisTemplate<String, Object> redisTemplate;

    public RedisNotificationPublisher(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void publish(List<SsePayload> payloads) {
        if (payloads.isEmpty()) return;

        Map<Long, List<SsePayload>> byReceiver = payloads.stream()
                .collect(Collectors.groupingBy(SsePayload::receiverId));

        try {
            byReceiver.forEach((receiverId, receiverPayloads) -> {
                String channel = CHANNEL_PREFIX + receiverId;
                RedisNotificationMessage message = RedisNotificationMessage.from(receiverPayloads);
                redisTemplate.convertAndSend(channel, message);
            });
            log.debug("알림 Redis 발행 완료: {} 건 → {} 채널", payloads.size(), byReceiver.size());
        } catch (Exception e) {
            log.error("알림 Redis 발행 실패, 로컬 SSE 폴백 실행: {} 건", payloads.size(), e);
            throw e;
        }
    }
}
