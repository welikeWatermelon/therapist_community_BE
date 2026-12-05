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

## 로컬 검증 결과 (2026-12-06)

| 항목 | 결과 |
|------|------|
| 단위/통합 테스트 502건 | PASS |
| 로컬 E2E (Docker Redis + PostgreSQL) | PASS |
| Redis 채널 `notification:sse` 활성 확인 | PASS |
| SSE로 알림 수신 확인 | PASS — `NEW_COMMENT` 타입 정상 수신 |

---

## TODO: 운영 배포 및 검증 (2026-12-07)

### 1단계: 운영 서버 확인 및 Redis 상태 점검

- [ ] EC2 SSH 접속 (`api.melonnetherapists.com`)
- [ ] Redis 접속 확인: `redis-cli -h <REDIS_HOST> ping`
- [ ] 현재 Redis에 설정된 `maxmemory-policy` 확인 (Pub/Sub은 메모리 사용 적음, 하지만 확인 필요)
- [ ] 운영 서버에 최신 main이 배포되었는지 확인
  ```bash
  # systemd 서비스 상태 확인
  sudo systemctl status backend
  ```

### 2단계: 최신 코드 배포

- [ ] `deploy` 브랜치에 main 최신 반영
  ```bash
  git checkout deploy
  git merge main
  git push origin deploy
  ```
- [ ] EC2에서 pull & 재기동
  ```bash
  cd /opt/backend
  git pull origin deploy
  ./gradlew clean build -x test
  sudo systemctl restart backend
  ```
- [ ] 서비스 정상 기동 확인
  ```bash
  curl -s https://api.melonnetherapists.com/api/v1/home
  ```

### 3단계: Redis Pub/Sub 동작 확인

- [ ] 서버 로그에서 `RedisMessageListenerContainer` 시작 확인
  ```bash
  journalctl -u backend --since "5 min ago" | grep -i "redis\|listener\|pubsub"
  ```
- [ ] Redis에서 `notification:sse` 채널 구독 확인
  ```bash
  redis-cli pubsub channels '*'
  # notification:sse 가 출력되어야 함
  ```

### 4단계: 운영 E2E 테스트

- [ ] E2E 스크립트 실행 (로컬 PC에서)
  ```bash
  bash verify/notification-e2e/run-e2e.sh https://api.melonnetherapists.com
  ```
  - **주의**: 운영 DB에 테스트 유저가 생성됨. 테스트 후 정리 필요
  - 운영에서는 `docker exec builders-db psql` 대신 직접 DB 접속으로 THERAPIST 권한 부여 필요
  - E2E 스크립트의 `[2] Promote to THERAPIST` 단계를 운영 DB 접속 방식으로 수정하거나, 이미 THERAPIST인 테스트 계정 사용

- [ ] 수동 테스트 (E2E 스크립트 대신)
  1. 브라우저/Postman에서 유저 A로 로그인 → SSE 구독 (`GET /api/v1/notifications/subscribe`)
  2. 다른 탭에서 유저 B로 로그인 → 유저 A의 게시글에 댓글 작성
  3. 유저 A의 SSE 스트림에 `event:notification` 도착 확인

### 5단계: 멀티 서버 검증 (스케일아웃 시)

> 현재 단일 EC2이면 이 단계는 스킵. 나중에 인스턴스 추가 시 수행.

- [ ] Nginx upstream에 서버 2대 등록 (8080, 8081)
- [ ] 유저 A: 서버 8080에서 SSE 구독
- [ ] 유저 B: 서버 8081에서 댓글 작성
- [ ] 유저 A가 알림을 수신하는지 확인
- [ ] Redis 중단 후 로컬 폴백 동작 확인

### 6단계: 테스트 데이터 정리

- [ ] E2E에서 생성한 테스트 유저 삭제 (`e2e_a@test.com`, `e2e_b@test.com`, `e2e_c@test.com`)
- [ ] 테스트 게시글/댓글/알림 삭제

---

## 트러블슈팅

### Redis 연결 실패 시

서버는 정상 기동된다. `NotificationEventListener`에서 Redis publish 실패 → catch → 로컬 `sendSseNotifications()` 폴백.
로그에 `Redis Pub/Sub 발행 실패, 로컬 SSE 폴백` WARN이 출력됨.

### Pub/Sub을 끄고 싶을 때

`application-prod.yaml`에 추가:
```yaml
notification:
  redis-pubsub:
    enabled: false
```
Pub/Sub Bean이 생성되지 않고, 기존 인프로세스 방식으로 동작.

### Redis 메모리 이슈

Pub/Sub 메시지는 Redis에 저장되지 않는다 (fire-and-forget). 구독자가 없으면 메시지는 버려짐.
따라서 Redis 메모리에 미치는 영향은 무시할 수 있는 수준.
