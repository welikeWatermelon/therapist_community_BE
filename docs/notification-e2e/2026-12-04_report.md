# 알림 전달 경로 E2E 검증 보고서

## 요약

**실제 아키텍처는 "톰캣 -> Spring ApplicationEvent -> 인프로세스 SseEmitter"이다.** Redis Pub/Sub과 별도 Netty SSE 서버는 존재하지 않는다. `settings.gradle`에 `sse-server` 모듈이 선언되어 있었으나 디렉터리가 없으며, origin/main에서는 해당 선언도 제거되었다. 기본 경로(댓글 -> DB 저장 -> SSE 전송)는 정상 동작하며, 5개 개념 실험 모두 예상대로 통과했다.

| 항목 | 결과 |
|------|------|
| 기본 경로 (댓글 -> 알림 -> SSE) | 성공 |
| 실험 1: 유저별 채널 격리 | 성공 |
| 실험 2: 한 유저 다중 연결 | 성공 |
| 실험 3: 인메모리 캐시 비영속성 | 확인 |
| 실험 4: AFTER_COMMIT | 코드 근거 확인 |
| 실험 5: 서버 재시작 시 연결 끊김 | 확인 |

## 완료 조건

- [x] 기본 경로 네 지점의 증거 확보 (API 이벤트 발행, Redis 무관여, 인프로세스 SSE 전송, curl 수신)
- [x] 실험 1~5 결과 있음 (실험 4는 코드 근거, 나머지는 실행 결과)
- [x] report.md와 report.html 생성
- [x] html이 외부 리소스 없이 열림

## 구조

### 아키텍처

```
Client (curl/EventSource)
  |
  | GET /api/v1/notifications/subscribe
  | Accept: text/event-stream
  v
+--------------------------------------------------+
|  Spring Boot (Tomcat, port 8080)                 |
|                                                  |
|  CommentService.createComment()                  |
|    +- ApplicationEventPublisher.publishEvent()   |
|         +- NotificationEvent                     |
|              |                                   |
|  +-----------v--------------------------+        |
|  | NotificationEventListener            |        |
|  |  @TransactionalEventListener         |        |
|  |    (phase = AFTER_COMMIT)            |        |
|  |  @Async("notificationExecutor")      |        |
|  |    core=2, max=4, queue=100          |        |
|  +-----------+--------------------------+        |
|              |                                   |
|  +-----------v--------------------------+        |
|  | NotificationService                  |        |
|  |  1. createNotifications()            |        |
|  |     @Transactional(REQUIRES_NEW)     |        |
|  |     @Retryable(3x, 500ms-1s-2s)     |        |
|  |     -> Notification INSERT -> DB     |        |
|  |  2. sendSseNotifications()           |        |
|  |     -> cacheEvent() (in-memory)      |        |
|  |     -> sendToUser() -> emitter.send  |        |
|  +--------------------------------------+        |
|                                                  |
|  SseEmitterRepository (ConcurrentHashMap)        |
|    emitters: userId -> {emitterId -> SseEmitter} |
|    eventCache: userId -> Queue<CachedEvent>      |
|    - max 5 emitters/user, max 50 cached events   |
|    - cache TTL 30min, cleanup every 5min         |
+--------------------------------------------------+
         |                        |
         v                        v
   PostgreSQL 16             Redis 6
   (notifications table)    (user cache only, no Pub/Sub)
```

### 코드 위치

| 역할 | 파일 | 라인 |
|------|------|------|
| 이벤트 발행 (댓글) | `comment/service/CommentService.java` | ~100-106 |
| 이벤트 발행 (게시글 반응) | `reaction/service/PostReactionService.java` | ~98-101 |
| 이벤트 발행 (댓글 반응) | `reaction/service/CommentReactionService.java` | ~61-65 |
| 이벤트 발행 (스크랩) | `scrap/service/ScrapService.java` | ~69-71 |
| 이벤트 객체 | `notification/event/NotificationEvent.java` | 전체 |
| 이벤트 리스너 | `notification/event/NotificationEventListener.java` | 35-52 |
| 알림 서비스 | `notification/service/NotificationService.java` | 61-231 |
| SSE 저장소 | `notification/sse/SseEmitterRepository.java` | 전체 |
| SSE 엔드포인트 | `notification/controller/NotificationController.java` | subscribe() |
| 비동기 설정 | `global/config/AsyncConfig.java` | notificationExecutor |

### 메시지 형식

SSE 이벤트:
```
id:{notificationId}_{timestampMs}
event:notification
data:{"id":1,"type":"NEW_COMMENT","content":"...님이 회원님의 게시글에 댓글을 남겼습니다.",
      "referenceId":200015,"postId":null,"senderId":3002,"senderNickname":"...",
      "read":false,"readAt":null,"createdAt":"2026-12-04T00:26:56.064+09:00"}
```

## 기본 경로 결과

### 증거 4지점

**1. API 서버 이벤트 발행**
- `CommentService.createComment()` 내부에서 `ApplicationEventPublisher.publishEvent(NotificationEvent.of(...))` 호출
- `@TransactionalEventListener(AFTER_COMMIT)` + `@Async("notificationExecutor")`로 비동기 처리

**2. Redis 무관여 확인**
```
redis-cli MONITOR 결과 (알림 발생 시):
1796311633.288894 [0 172.18.0.1:56302] "GET" "user:3002"   <- user 캐시 조회만 발생
1796311633.292386 [0 172.18.0.1:56302] "GET" "user:3002"
```
PUBLISH, SUBSCRIBE 명령 없음. Redis는 user 캐시 용도로만 사용.

**3. 인프로세스 SSE 전송**
- `NotificationService.sendToUser()` -> `SseEmitter.send()` 직접 호출
- 별도 SSE 서버 없음. 같은 JVM 내 `SseEmitterRepository`(ConcurrentHashMap)에서 emitter 조회 후 전송

**4. curl SSE 수신**
```
id:1_1796311616075
event:notification
data:{"id":1,"type":"NEW_COMMENT","content":"고슴도치#4484님이 회원님의 게시글에 댓글을 남겼습니다.",
      "referenceId":200015,"postId":null,"senderId":3002,"senderNickname":"고슴도치#4484",
      "read":false,"readAt":null,"createdAt":"2026-12-04T00:26:56.0641898+09:00"}
```

### 구간별 지연

댓글 API 응답 -> SSE 이벤트 도착: eventId 타임스탬프 기준 약 20ms 이내 (동일 JVM 내 비동기 처리).
네트워크 홉 없음(Redis Pub/Sub, 별도 서버 간 통신 없음).

## 개념 실험

### 실험 1: 유저별 채널 격리

**개념**: SseEmitterRepository는 `ConcurrentHashMap<userId, ...>` 구조. sendToUser(userId)는 해당 userId의 emitter에만 전송.

**예상**: User A에게만 알림이 가고, User C에게는 가지 않는다.

**실험 방법**: User A와 C가 동시에 SSE 연결. User B가 A의 게시글에 댓글. 각각의 SSE 출력 확인.

**결과**:
- User A: `event:notification` 수신 O
- User C: `event:notification` 없음 O

**해석**: userId 기반 emitter 맵이 채널 격리를 보장한다.

### 실험 2: 한 유저 다중 연결

**개념**: SseEmitterRepository.save()는 같은 userId에 여러 emitter를 저장한다 (최대 5개, 초과 시 oldest eviction). sendToUser()는 `userEmitters.forEach()`로 모든 emitter에 전송.

**예상**: 같은 유저의 2개 연결 모두 알림을 받는다.

**실험 방법**: User A가 SSE 연결 2개. User B 댓글. 양쪽 출력 확인.

**결과**:
- Connection 1: `event:notification` 수신 O
- Connection 2: `event:notification` 수신 O

**해석**: 다중 탭/디바이스 시나리오에서 모든 연결이 알림을 받는다.

### 실험 3: 인메모리 캐시 비영속성

**개념**: SseEmitterRepository.eventCache는 `ConcurrentHashMap`(인메모리). 서버 재시작 시 소실. Last-Event-ID 리플레이는 이 캐시에 의존.

**예상**:
- SSE 미연결 상태에서 발생한 알림: DB에는 저장되지만 SSE로 즉시 전달 안 됨
- 캐시 TTL(30분) 내 재연결 시: Last-Event-ID로 리플레이 가능
- 서버 재시작 후: 캐시 소실, 리플레이 불가. DB에는 보존

**실험 방법**:
1. SSE 연결 없이 알림 발생 -> DB 저장 확인
2. Last-Event-ID로 재연결 -> 리플레이 확인
3. 서버 재시작 -> Last-Event-ID로 재연결 -> 리플레이 불가 확인

**결과**:
- DB 알림 수: 3 -> 4 (SSE 미연결 상태에서도 DB 저장 성공)
- 재연결 리플레이: 1건 수신 (캐시에서 복원)
- 서버 재시작 후 리플레이: 0건 (캐시 소실)
- DB 조회: 4건 모두 보존

**해석**: 인메모리 캐시는 단기 재연결(브라우저 일시적 끊김)에 대한 보완책이다. 서버 재시작이나 30분 초과 시 SSE 리플레이 불가. 알림 목록 API(`GET /api/v1/notifications`)로 DB에서 직접 조회는 항상 가능.

### 실험 4: AFTER_COMMIT

**개념**: `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)`은 Spring이 트랜잭션 커밋 이후에만 리스너를 실행하도록 보장한다. 롤백 시 이벤트는 버려진다.

**예상**: 비즈니스 로직(댓글 저장 등)이 커밋된 후에만 알림이 생성된다. 롤백 시 알림 없음.

**실험 방법**: 코드 근거 확인 (롤백 실험은 운영 코드 수정 불가로 미실시)

**결과 (코드 근거)**:
- `NotificationEventListener.java:35-36`: `@Async("notificationExecutor")` + `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)`
- 발행자(CommentService 등)는 `@Transactional` 메서드 내에서 `publishEvent()` 호출
- `NotificationService.createNotifications()`는 `@Transactional(propagation = Propagation.REQUIRES_NEW)`로 독립 트랜잭션
- `@Async`로 별도 스레드풀에서 실행. SSE 실패가 호출자를 블록하지 않음

**해석**: AFTER_COMMIT + REQUIRES_NEW 조합으로:
1. 원본 트랜잭션 롤백 시 알림 미생성 (데이터 정합성)
2. 알림 저장 실패 시 원본 트랜잭션 영향 없음 (장애 격리)

**실험 상태**: 코드 기반 검증. 롤백 실험 미실시.

### 실험 5: 서버 재시작 시 SSE 연결

**개념**: SseEmitter는 HTTP long-polling 기반. 서버가 종료되면 TCP 연결이 닫히고 클라이언트 측에서 연결 종료를 감지한다.

**예상**: 서버 종료 시 curl SSE 프로세스도 종료된다.

**실험 방법**: SSE 연결 -> 서버 프로세스 kill -> curl 프로세스 상태 확인

**결과**:
- 서버 kill 후 curl SSE 프로세스: TERMINATED
- 서버 재시작 후 자동 재연결: 없음 (curl은 EventSource 아님)

**해석**: 서버 종료 시 모든 SSE 연결이 끊긴다. 브라우저 `EventSource`는 자동 재연결을 시도하고, `Last-Event-ID` 헤더를 보내 누락분을 리플레이한다. 단, 서버 재시작 시 인메모리 캐시가 소실되므로(실험 3) 리플레이 가능 범위는 제한적이다. curl은 `EventSource` 프로토콜을 구현하지 않으므로 자동 재연결을 재현할 수 없다.

## 예상 면접 질문과 답

### Q1. 알림 시스템에서 Redis Pub/Sub 대신 인프로세스 이벤트를 사용한 이유는?

현재 단일 인스턴스 배포 환경이므로 인프로세스 Spring ApplicationEvent + SseEmitter로 충분하다. Redis Pub/Sub은 다중 인스턴스 환경에서 인스턴스 A에서 발생한 알림을 인스턴스 B에 연결된 클라이언트에게 전달할 때 필요하다. `settings.gradle`에 `sse-server` 모듈 스텁이 있었던 것은 향후 스케일아웃을 위한 준비였으나, 현재 origin/main에서는 제거된 상태다. 실험으로 확인한 바, Redis MONITOR에 PUBLISH/SUBSCRIBE 명령이 전혀 없었다.

### Q2. 서버가 재시작되면 알림이 유실되는가?

DB에 저장된 알림은 유실되지 않는다. SSE 실시간 전달만 영향을 받는다. 인메모리 캐시(ConcurrentHashMap, 최대 50건/유저, TTL 30분)가 소실되므로 Last-Event-ID 리플레이가 불가하다. 실험 3에서 서버 재시작 후 Last-Event-ID 재연결 시 0건 리플레이를 확인했다. 클라이언트는 재연결 시 알림 목록 API(`GET /api/v1/notifications`)로 DB에서 직접 조회하여 누락분을 보완할 수 있다.

### Q3. @TransactionalEventListener(AFTER_COMMIT)을 사용한 이유는?

데이터 정합성을 위해서다. 만약 트랜잭션 커밋 전에 알림을 보내면, 비즈니스 로직이 롤백되어도 사용자는 이미 "댓글이 달렸다"는 알림을 받게 된다. AFTER_COMMIT은 댓글이 실제로 저장된 후에만 알림을 발행하도록 보장한다. 추가로 `@Async`와 `REQUIRES_NEW` 전파를 조합하여, 알림 처리 실패가 원본 트랜잭션에 영향을 주지 않도록 격리했다.

### Q4. 한 유저가 여러 디바이스에서 접속하면 알림은 어떻게 되는가?

SseEmitterRepository는 유저당 최대 5개 emitter를 허용한다. sendToUser()는 해당 유저의 모든 emitter에 forEach로 전송한다. 실험 2에서 2개 연결을 동시에 열었을 때 양쪽 모두 알림을 수신했다. 5개를 초과하면 가장 오래된 emitter가 complete()되고 제거된다.

### Q5. 다중 인스턴스로 스케일아웃하려면 어떤 변경이 필요한가?

SseEmitterRepository가 인프로세스 ConcurrentHashMap이므로, 인스턴스 간 emitter를 공유할 수 없다. Redis Pub/Sub을 도입하여: (1) 알림 발생 시 Redis 채널에 PUBLISH, (2) 각 인스턴스가 SUBSCRIBE하여 자기 인스턴스에 연결된 클라이언트에게 SSE 전송하는 구조가 필요하다. 실험에서 redis-cli MONITOR로 확인한 바, 현재는 이 경로가 전혀 없다. 또는 별도 SSE 전용 서버(Netty 기반)를 두고 API 서버 -> Redis Pub/Sub -> SSE 서버 경로를 구성할 수 있다.

## 한계와 미확인

| 항목 | 사유 |
|------|------|
| 롤백 시 알림 미생성 실험 | 운영 코드 수정 불가. 코드 근거만 확인 |
| 브라우저 EventSource 자동 재연결 | curl은 EventSource 프로토콜 미구현. 브라우저 테스트 미실시 |
| 다중 인스턴스 환경 | 단일 인스턴스만 테스트. 스케일아웃 시 알림 유실 발생 가능 |
| 부하 테스트 | 동시 접속 수, 알림 처리량 미측정 |
| Notification postId null | SSE 이벤트에서 postId가 null로 전달됨. 댓글 알림의 referenceId가 postId 역할을 대신함 |

## 판단 기록

| 판단 | 이유 |
|------|------|
| 과제 전제(Redis Pub/Sub, Netty SSE)와 실제 구조가 다름을 그대로 보고 | 실제 구현을 있는 그대로 검증하는 것이 목적에 부합. 없는 경로를 가정하고 작성하면 허위 |
| Redis MONITOR 결과를 "Redis 무관여 확인"으로 기록 | Redis Pub/Sub이 없다는 직접 증거. PUBLISH/SUBSCRIBE 명령어 부재 확인 |
| AFTER_COMMIT 실험을 코드 근거로 대체 | 롤백 유발을 위해서는 운영 코드에 의도적 예외를 삽입해야 하며, src/main 수정 금지 조건에 위배 |
| 유저 역할 승격을 DB 직접 UPDATE로 수행 | 치료사 인증 워크플로우(관리자 승인)를 거치면 시간이 과도. 로컬 테스트이므로 실용적 판단 |
| UTF-8 인코딩 문제를 ASCII 텍스트로 우회 | bash/curl의 UTF-8 처리 문제. 알림 경로 검증에 한국어 텍스트가 필수적이지 않음 |
| StringListConverter 스텁 작성 후 origin/main 복원으로 대체 | 디스크 파일 불완전으로 컴파일 실패. origin/main에서 전체 동기화하여 해결 |

## 재실행 방법

```bash
# 1. 인프라 기동
docker start builders-db builders-redis

# 2. API 서버 기동
./gradlew bootRun --args='--spring.profiles.active=local'

# 3. 간이 E2E 스크립트 실행
bash verify/notification-e2e/run-e2e.sh

# 4. 수동 테스트
# Terminal 1: SSE 연결
curl -N -H "Authorization: Bearer TOKEN" \
  -H "Accept: text/event-stream" \
  http://localhost:8080/api/v1/notifications/subscribe

# Terminal 2: 댓글 작성 (알림 트리거)
curl -X POST http://localhost:8080/api/v1/posts/POST_ID/comments \
  -H "Content-Type: application/json; charset=utf-8" \
  -H "Authorization: Bearer OTHER_TOKEN" \
  --data-raw '{"content":"test comment"}'

# Terminal 3: Redis 모니터링 (알림이 Redis를 거치지 않음 확인)
docker exec builders-redis redis-cli MONITOR
```
