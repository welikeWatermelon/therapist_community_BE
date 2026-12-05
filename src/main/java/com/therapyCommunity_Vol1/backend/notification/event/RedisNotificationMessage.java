package com.therapyCommunity_Vol1.backend.notification.event;

import com.therapyCommunity_Vol1.backend.notification.dto.NotificationResponse;
import com.therapyCommunity_Vol1.backend.notification.service.NotificationService.SsePayload;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Redis Pub/Sub 채널로 전송되는 알림 메시지.
 * 한 이벤트에서 발생한 모든 알림 payload를 묶어서 전송한다.
 */
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class RedisNotificationMessage {

    private List<Payload> payloads;

    public static RedisNotificationMessage from(List<SsePayload> ssePayloads) {
        List<Payload> converted = ssePayloads.stream()
                .map(p -> new Payload(p.receiverId(), p.eventId(), p.response()))
                .toList();
        return new RedisNotificationMessage(converted);
    }

    public List<SsePayload> toSsePayloads() {
        return payloads.stream()
                .map(p -> new SsePayload(p.receiverId, p.eventId, p.response))
                .toList();
    }

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Payload {
        private Long receiverId;
        private String eventId;
        private NotificationResponse response;
    }
}
