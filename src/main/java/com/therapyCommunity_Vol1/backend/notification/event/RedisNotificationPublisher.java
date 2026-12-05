package com.therapyCommunity_Vol1.backend.notification.event;

import com.therapyCommunity_Vol1.backend.notification.service.NotificationService.SsePayload;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@ConditionalOnProperty(name = "notification.redis-pubsub.enabled", havingValue = "true", matchIfMissing = true)
public class RedisNotificationPublisher {

    private final RedisTemplate<String, Object> redisTemplate;
    private final ChannelTopic topic;

    public RedisNotificationPublisher(RedisTemplate<String, Object> redisTemplate, ChannelTopic notificationTopic) {
        this.redisTemplate = redisTemplate;
        this.topic = notificationTopic;
    }

    public void publish(List<SsePayload> payloads) {
        if (payloads.isEmpty()) return;

        RedisNotificationMessage message = RedisNotificationMessage.from(payloads);
        try {
            redisTemplate.convertAndSend(topic.getTopic(), message);
            log.debug("알림 Redis 발행 완료: {} 건", payloads.size());
        } catch (Exception e) {
            log.error("알림 Redis 발행 실패, 로컬 SSE 폴백 실행: {} 건", payloads.size(), e);
            // Redis 장애 시 로컬 인스턴스에서라도 전송
            throw e;
        }
    }
}
