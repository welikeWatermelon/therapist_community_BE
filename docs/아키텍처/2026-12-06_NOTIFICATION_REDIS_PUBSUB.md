# 알림 시스템: Redis Pub/Sub 멀티 서버 확장

> 2026-12-06 작성 | 브랜치: `feat/notification-redis-pubsub`

## 배경

기존 알림 시스템은 인프로세스 `SseEmitter` + `ConcurrentHashMap`으로 동작했다.
단일 서버에서는 문제없지만, 서버를 2대 이상 띄우면 유저의 SSE 연결이 다른 인스턴스에 있을 때 알림을 전달할 수 없다.

## 변경 전 흐름

```
댓글/반응/스크랩
  → ApplicationEventPublisher.publishEvent(NotificationEvent)
  → @Async("notificationExecutor") + @TransactionalEventListener(AFTER_COMMIT)
  → NotificationService.createNotifications()     [DB 저장, @Retryable 3회]
  → NotificationService.sendSseNotifications()    [인메모리 SseEmitter 직접 전송]
```

**한계**: `SseEmitterRepository`는 JVM 로컬 `ConcurrentHashMap`이라 다른 인스턴스의 emitter를 알 수 없음.

## 변경 후 흐름

```
댓글/반응/스크랩
  → ApplicationEventPublisher.publishEvent(NotificationEvent)
  → @Async("notificationExecutor") + @TransactionalEventListener(AFTER_COMMIT)
  → NotificationService.createNotifications()     [DB 저장 — 변경 없음]
  → RedisNotificationPublisher.publish()           [Redis 채널 "notification:sse"로 발행]
      ↓ (모든 인스턴스가 구독 중)
  → RedisNotificationSubscriber.onMessage()
      → NotificationService.sendSseNotifications() [자기 서버의 SseEmitter로 전송]
```

### 핵심 설계 결정

| 결정 | 이유 |
|------|------|
| DB 저장은 발행자 인스턴스에서만 1회 | 중복 저장 방지. Redis 메시지에는 이미 완성된 `NotificationResponse`만 담김 |
| Redis 장애 시 로컬 SSE 폴백 | `NotificationEventListener`에서 publish 실패 → catch → 로컬 `sendSseNotifications()` 호출 |
| `ConditionalOnProperty` 활용 | `notification.redis-pubsub.enabled=false`면 Pub/Sub Bean 미생성, 기존 인프로세스 방식으로 동작 |
| `GenericJackson2JsonRedisSerializer` 재사용 | 같은 앱 멀티 인스턴스이므로 `@class` 메타데이터로 역직렬화 가능 |

## 변경 파일

| 파일 | 변경 |
|------|------|
| `notification/event/RedisNotificationMessage.java` | 신규 — Redis 전송용 DTO |
| `notification/event/RedisNotificationPublisher.java` | 신규 — `RedisTemplate.convertAndSend()` |
| `notification/event/RedisNotificationSubscriber.java` | 신규 — `MessageListener` 구현 |
| `global/config/RedisConfig.java` | 수정 — `ChannelTopic` + `RedisMessageListenerContainer` Bean 추가 |
| `notification/event/NotificationEventListener.java` | 수정 — Redis publish + 로컬 폴백 |
| `notification/dto/NotificationResponse.java` | 수정 — `@NoArgsConstructor` 추가 (Jackson 역직렬화) |
| `verify/notification-e2e/run-e2e.sh` | 수정 — `BASE` URL 파라미터화 (로컬/운영 겸용) |
| `src/test/resources/application.yaml` | 수정 — 테스트 시 Pub/Sub 비활성화 |

## 설정

### 운영/개발 (기본값 — Pub/Sub 활성)

별도 설정 불필요. `notification.redis-pubsub.enabled`의 기본값이 `true`.

### 테스트 환경 (Pub/Sub 비활성)

```yaml
notification:
  redis-pubsub:
    enabled: false
```

Redis 없이 기존 인프로세스 방식으로 동작.

## 안 건드린 것

- `SseEmitterRepository` — 각 인스턴스의 로컬 emitter 관리. 변경 불필요
- `NotificationService.subscribe()` — SSE 구독 로직. 변경 불필요
- `NotificationService.createNotifications()` — DB 저장 로직. 변경 불필요
- `NotificationController` — API 엔드포인트. 변경 불필요

## E2E 테스트

```bash
# 로컬
bash verify/notification-e2e/run-e2e.sh

# 운영
bash verify/notification-e2e/run-e2e.sh https://api.melonnetherapists.com
```

## 멀티 서버 검증 체크리스트

- [ ] Redis 연결 확인 (`redis-cli ping`)
- [ ] 서버 2대 기동 (포트 8080, 8081)
- [ ] 유저 A: 서버 8080에서 SSE 구독
- [ ] 유저 B: 서버 8081에서 댓글 작성
- [ ] 유저 A가 알림을 수신하는지 확인
- [ ] Redis 중단 후 로컬 폴백 동작 확인
