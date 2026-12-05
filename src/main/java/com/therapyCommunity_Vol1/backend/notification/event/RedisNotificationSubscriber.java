package com.therapyCommunity_Vol1.backend.notification.event;

import com.therapyCommunity_Vol1.backend.notification.service.NotificationService;
import com.therapyCommunity_Vol1.backend.notification.service.NotificationService.SsePayload;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@ConditionalOnProperty(name = "notification.redis-pubsub.enabled", havingValue = "true", matchIfMissing = true)
public class RedisNotificationSubscriber implements MessageListener {

    private final NotificationService notificationService;
    private final GenericJackson2JsonRedisSerializer serializer = new GenericJackson2JsonRedisSerializer();

    public RedisNotificationSubscriber(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            RedisNotificationMessage redisMessage =
                    (RedisNotificationMessage) serializer.deserialize(message.getBody());
            if (redisMessage == null || redisMessage.getPayloads() == null) return;

            List<SsePayload> payloads = redisMessage.toSsePayloads();
            notificationService.sendSseNotifications(payloads);
            log.debug("Redis 알림 수신 → 로컬 SSE 전송: {} 건", payloads.size());
        } catch (Exception e) {
            log.error("Redis 알림 메시지 처리 실패", e);
        }
    }
}
