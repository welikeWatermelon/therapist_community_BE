package com.therapyCommunity_Vol1.backend.notification.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.therapyCommunity_Vol1.backend.notification.service.NotificationService.SsePayload;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
@ConditionalOnProperty(name = "notification.redis-pubsub.enabled", havingValue = "true", matchIfMissing = true)
public class RedisNotificationPublisher {

    private static final String CHANNEL_PREFIX = "sse:notifications:";

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public RedisNotificationPublisher(StringRedisTemplate stringRedisTemplate, ObjectMapper objectMapper) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
    }

    public void publish(List<SsePayload> payloads) {
        if (payloads.isEmpty()) return;

        Map<Long, List<SsePayload>> byReceiver = payloads.stream()
                .collect(Collectors.groupingBy(SsePayload::receiverId));

        try {
            byReceiver.forEach((receiverId, receiverPayloads) -> {
                String channel = CHANNEL_PREFIX + receiverId;
                RedisNotificationMessage message = RedisNotificationMessage.from(receiverPayloads);
                String json = toJson(message);
                stringRedisTemplate.convertAndSend(channel, json);
            });
            log.debug("알림 Redis 발행 완료: {} 건 → {} 채널", payloads.size(), byReceiver.size());
        } catch (Exception e) {
            log.error("알림 Redis 발행 실패, 로컬 SSE 폴백 실행: {} 건", payloads.size(), e);
            throw e;
        }
    }

    private String toJson(RedisNotificationMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("알림 메시지 JSON 직렬화 실패", e);
        }
    }
}
