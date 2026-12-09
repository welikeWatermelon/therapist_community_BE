<div align="center">

# MelonMe — Backend

### 인지 발달 치료사를 위한 치료 자료 공유 · 피드백 커뮤니티

![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5.10-6DB33F?logo=springboot&logoColor=white)
![Java](https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16_+_pg__trgm_+_pgvector-4169E1?logo=postgresql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-7-DC382D?logo=redis&logoColor=white)
![Spring AI](https://img.shields.io/badge/Spring_AI-OpenAI_Embedding-6DB33F?logo=spring&logoColor=white)
![AWS](https://img.shields.io/badge/AWS-EC2_·_S3_·_ECR-232F3E?logo=amazonwebservices&logoColor=white)
![GitHub Actions](https://img.shields.io/badge/CI%2FCD-GitHub_Actions-2088FF?logo=githubactions&logoColor=white)

🔗 [melonnetherapists.com](https://www.melonnetherapists.com/)

**비즈니스 도메인 18개 · Flyway V1~V52 · REST 엔드포인트 88개 · 테스트 메서드 498개**

</div>

---

## 목차

1. [서비스 소개](#1-서비스-소개)
2. [전체 아키텍처](#2-전체-아키텍처)
3. [요청 하나가 처리되는 흐름](#3-요청-하나가-처리되는-흐름)
4. [도메인 구성과 의존 규칙](#4-도메인-구성과-의존-규칙)
5. [내가 구현한 것 (김영준)](#5-내가-구현한-것-김영준)
   - [5-1. 키워드 / 의미 검색](#5-1-키워드--의미-검색--314ms--03ms)
   - [5-2. 도메인 순환 참조 제거](#5-2-도메인-순환-참조-제거--facade--도메인-이벤트)
   - [5-3. 실시간 알림과 SSE 서버 분리](#5-3-실시간-알림과-sse-서버-분리--6268oom--20000-연결)
   - [5-4. 팔로우와 게시글 공개 범위](#5-4-팔로우와-게시글-공개-범위)
   - [5-5. 1:1 쪽지](#5-5-11-쪽지)
6. [팀이 함께 만든 기능](#6-팀이-함께-만든-기능)
7. [패키지 구조](#7-패키지-구조)
8. [테스트](#8-테스트)
9. [실행 방법](#9-실행-방법)
10. [배포와 운영](#10-배포와-운영)
11. [문서 안내](#11-문서-안내)

---

## 1. 서비스 소개

MelonMe는 **면허 인증을 마친 인지 발달 치료사**들이 치료 자료를 공유하고, 경력이 짧은 치료사가 경력자에게 피드백을 받는 커뮤니티입니다.
치료사 대상 주간 인터뷰에서 나온 두 가지 요구("치료 자료를 모아 볼 곳이 없다", "초보 치료사가 물어볼 곳이 없다")에서 시작했습니다.

| 항목 | 내용 |
|---|---|
| 기간 | 2026.01 ~ 현재 (운영 중) |
| 팀 | 7명 — 백엔드 2 · 프론트 1 · 클라우드 2 · 디자인 1 · PM 1 |
| 내 역할 | 백엔드 — **검색, 실시간 알림(SSE), 도메인 의존 구조 정리, 팔로우 · 쪽지** |
| 사용자 규모 | 가입 74명, MAU 29명 (인프라는 타겟 10,000명 기준으로 설계) |

### 주요 기능

- **게시글**: 일반 글(COMMUNITY) · 자료 글(RESOURCE) · 고민 카드(CONCERN_CARD), 이미지 · 영상 · 첨부파일
- **공개 범위**: 전체 공개 / 치료사 공개 / 팔로워 공개 / 인증 팔로워 공개
- **검색**: 키워드 검색(pg_trgm) ↔ 의미 검색(pgvector)을 설정값으로 전환
- **소통**: 대댓글, 반응 3종, 스크랩, 팔로우, 1:1 쪽지, 실시간 알림 10종
- **치료사 인증**: 면허 제출 → 관리자 심사 → 승인/반려
- **AI**: 지식베이스(RAG) 기반 AI 자동 댓글 초안 + 관리자 검수

---

## 2. 전체 아키텍처

```mermaid
flowchart LR
    Client[Web / Mobile]

    subgraph EC2["AWS EC2"]
        API["API 서버<br/>Spring Boot (Tomcat)<br/>18개 도메인 모놀리식"]
        SSE["SSE 서버<br/>Spring WebFlux (Netty)<br/>알림 전송 전용"]
    end

    PG[("PostgreSQL 16<br/>pg_trgm · pgvector")]
    Redis[("Redis 7<br/>캐시 · Pub/Sub")]
    S3[(AWS S3)]
    OpenAI[OpenAI Embedding]
    Gemini[Gemini]

    Client -- REST --> API
    Client -- "SSE 구독" --> SSE
    API --> PG
    API --> Redis
    API -- "알림 발행<br/>sse:notifications:{userId}" --> Redis
    Redis -- "사용자별 채널 구독" --> SSE
    API --> S3
    API --> OpenAI
    API --> Gemini
```

- **API 서버**는 하나의 Spring Boot 모놀리식입니다. 18개 도메인이 패키지로 나뉘어 있고, 도메인 사이 호출 규칙을 정해 두었습니다([4장](#4-도메인-구성과-의존-규칙)).
- **SSE 서버**는 알림 전송만 담당하는 WebFlux(Netty) 서버입니다. API 서버가 Redis에 알림을 발행하면 SSE 서버가 사용자별 채널을 구독해 브라우저로 내려보냅니다([5-3](#5-3-실시간-알림과-sse-서버-분리--6268oom--20000-연결)).
  SSE 서버는 별도 배포 단위로 관리하고, 이 저장소에는 API 서버 쪽 발행 코드와 Redis 장애 시 쓰는 로컬 SSE 폴백 코드가 들어 있습니다.
- **PostgreSQL** 하나로 관계형 데이터, 키워드 검색 인덱스(GIN), 벡터 검색 인덱스(HNSW)를 모두 처리합니다. 별도 검색 엔진은 두지 않았습니다.

---

## 3. 요청 하나가 처리되는 흐름

"게시글에 스크랩을 누른다"는 요청을 예로 들면 다음 순서로 처리됩니다.

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant F as JwtAuthenticationFilter
    participant S as ScrapService
    participant P as PostVisibilityAccessPolicy
    participant L as PostPopularityEventListener
    participant N as NotificationEventListener
    participant R as Redis

    C->>F: POST /posts/{id}/scrap (Bearer 토큰)
    F->>F: 토큰 검증, 유저 조회 (Redis 캐시 → DB)
    F->>S: addScrap()
    Note over S: @Transactional 시작
    S->>P: checkAccess() 공개 범위 확인
    S->>S: 스크랩 저장
    S-->>L: PopularityRecalculationEvent (동기)
    L->>L: 인기도 점수 재계산 (같은 트랜잭션)
    S-->>N: NotificationEvent
    Note over S: 커밋
    N->>N: AFTER_COMMIT · @Async<br/>알림 DB 저장
    N->>R: 수신자 채널로 발행
```

1. **인증** — `JwtAuthenticationFilter`가 Access Token을 검증합니다. 매 요청마다 실행되는 경로라 유저 정보는 Redis 캐시(`user:{id}`)를 먼저 보고 없을 때만 DB를 조회합니다.
2. **인가** — 역할(USER / THERAPIST / ADMIN)별 접근 규칙은 메서드마다 애노테이션을 붙이지 않고 `SecurityConfig` 한 곳에서 관리합니다.
3. **비즈니스 로직** — Controller → Service(`@Transactional`) → Repository. 응답은 `ApiResponse.success(data)`, 오류는 `CustomException(ErrorCode)` → `GlobalExceptionHandler`로 형식을 통일했습니다.
4. **부수 작업** — 성격에 따라 두 가지로 나눴습니다.
   - **같이 성공하고 같이 실패해야 하는 작업**(인기도 재계산)은 동기 `@EventListener`로 같은 트랜잭션 안에서 처리합니다.
   - **본 작업과 분리해도 되는 작업**(알림, 검색 임베딩, 행동 로그, AI 댓글)은 `@TransactionalEventListener(AFTER_COMMIT)` + `@Async`로 커밋 이후 별도 스레드풀에서 처리합니다. 본 작업이 롤백되면 실행되지 않고, 요청 스레드를 붙잡지 않습니다.

비동기 작업은 기능별로 스레드풀을 나눠, 한 기능이 밀려도 다른 기능에 영향이 가지 않게 했습니다.

| Executor | core / max / queue | 담당 |
|---|---|---|
| `notificationExecutor` | 2 / 4 / 100 | 알림 저장 · 발행 |
| `analyticsExecutor` | 2 / 8 / 500 | 사용자 행동 로그 적재 |
| `embeddingExecutor` | 2 / 4 / 50 | 게시글 검색 임베딩 생성 |
| `aiCommentExecutor` | 1 / 2 / 50 | AI 자동 댓글 생성 |
| `knowledgeIngestionExecutor` | 1 / 2 / 20 | 지식 문서 인제스션 |

---

## 4. 도메인 구성과 의존 규칙

base package: `com.therapyCommunity_Vol1.backend`

| 도메인 | 설명 |
|---|---|
| `auth` | 회원가입 · 로그인 · JWT 재발급 (Refresh Token Family Rotation) |
| `user` | 프로필, 역할 (USER / THERAPIST / ADMIN) |
| `therapist` | 치료사 면허 인증 신청 · 심사 |
| `post` | 게시글, 미디어 업로드, 피드, **검색 전략** |
| `comment` | 대댓글 (최대 depth 2), soft delete |
| `reaction` | 게시글 · 댓글 반응 |
| `scrap` | 게시글 북마크 |
| `follow` | 치료사 팔로우, 팔로워 전용 공개 범위 |
| `message` | 1:1 쪽지, 관리자 전체 발송 |
| `notification` | 알림 저장 · 조회, SSE 구독, Redis 발행 |
| `jobpost` | 구인공고 |
| `autocomment` | AI 자동 댓글 + 관리자 검수 |
| `knowledge` | 지식베이스 (문서 추출 → 청킹 → 임베딩) |
| `analytics` | 행동 로그 월별 파티셔닝, 통계 집계 |
| `admin` | 인증 심사, AI 댓글 검수, 임베딩 백필 |
| `application` | 마이페이지 Facade (여러 도메인 조회 집계) |
| `file` | 파일 저장소 추상화 (S3 / Local) |
| `meta` | 홈, 약관 |
| `global` | 보안, 캐시, 예외, 스레드풀, 공통 응답 |

### 도메인끼리 호출하는 규칙

도메인 경계를 지키기 위해 **다른 도메인의 Repository는 직접 주입하지 않고, 반드시 그 도메인의 Service를 거치도록** 했습니다. 그다음 도메인 사이 호출을 상황별로 네 가지로 나눴습니다.

| 상황 | 방법 | 예시 |
|---|---|---|
| 결과가 바로 필요한 조회 · 검증 | **Service 직접 호출** (42곳, 약 78%) | 게시글 조회 시 팔로우 여부 확인 |
| 사용자 행동 하나가 여러 도메인을 묶어서 움직임 | **Facade** | `FollowFacade`(언팔로우 + 스크랩 정리), `MyPageFacade` |
| 주 작업 뒤에 따라오는 공통 부수 작업 | **동기 도메인 이벤트** | `PopularityRecalculationEvent` |
| 무겁고, 트랜잭션을 분리해도 되는 작업 | **비동기 이벤트 + 전용 스레드풀** | 알림, 임베딩, AI 댓글, 행동 로그 |

이 규칙은 문서로 정리해 팀에 공유했고, 팀원들이 쓰는 Claude Code가 따르도록 프로젝트 `CLAUDE.md`에도 넣었습니다. 이후 도메인 순환 참조는 다시 생기지 않았습니다.

---

## 5. 내가 구현한 것 (김영준)

### 5-1. 키워드 / 의미 검색 — 314ms → 0.3ms

> 20만 건 데이터, 3~4글자 키워드 기준 실험

#### 문제

초기 검색은 `LIKE '%검색어%'`였습니다. 앞에 `%`가 붙으면 B-Tree 인덱스를 쓰지 못해 전체 테이블을 훑었고(Seq Scan), 글자가 그대로 들어 있는 글만 찾을 수 있어 "화남"으로 "분노 감정" 글을 찾는 식의 검색은 불가능했습니다.

#### 해결 — 검색 방식을 전략 패턴으로 분리

```mermaid
classDiagram
    class PostSearchStrategy {
        <<interface>>
        search(condition, lastScore, lastId, size, canViewPrivate)
    }
    class GinTrigramSearchStrategy {
        pg_trgm + GIN
        word_similarity 정렬
    }
    class PgVectorSearchStrategy {
        OpenAI 임베딩 1536차원
        pgvector HNSW
    }
    class SearchResultAssembler {
        ID·점수 → 게시글 조립
        PRIVATE 미리보기 마스킹
    }
    PostSearchStrategy <|.. GinTrigramSearchStrategy
    PostSearchStrategy <|.. PgVectorSearchStrategy
    GinTrigramSearchStrategy --> SearchResultAssembler
    PgVectorSearchStrategy --> SearchResultAssembler
```

`app.search.strategy` 설정값 하나로 구현체가 바뀝니다(`@ConditionalOnProperty`). 호출하는 `PostService`는 어떤 검색이 동작하는지 모릅니다.

**① 키워드 검색 — `GinTrigramSearchStrategy` (기본값)**

- 문자열을 3글자씩 쪼갠 trigram에 **GIN 인덱스**를 걸어, 부분 문자열 검색에서도 인덱스를 탑니다.
- 후보는 `:keyword <% search_text`(word_similarity) **OR** `ILIKE`로 모으고, 둘 다 같은 GIN 인덱스를 써서 BitmapOr로 합칩니다.
- 정렬은 `word_similarity()` 점수 순입니다. 긴 본문에서 `similarity()`는 점수가 낮게 나와서 `word_similarity()`로 바꿨습니다.
- 임계값은 `SET LOCAL pg_trgm.word_similarity_threshold = 0.1`로 **해당 트랜잭션 안에서만** 바꿔, 다른 쿼리에 영향을 주지 않습니다.
- `LOWER()`로 컬럼을 감싸면 GIN 인덱스를 못 타는 문제를 발견해, 소문자로 미리 저장한 `search_text` 컬럼을 검색합니다.

**② 의미 검색 — `PgVectorSearchStrategy`**

- 게시글 본문과 검색어를 Spring AI로 OpenAI `text-embedding-3-small`(1536차원) 벡터로 만들고, pgvector **HNSW 인덱스**로 코사인 거리가 가까운 글을 찾습니다.
- 첫 페이지 결과가 3건 미만이면 최소 유사도를 0.2로 낮춰 한 번 더 찾습니다. 이때는 다음 페이지 커서가 어긋나므로 `hasNext=false`로 응답합니다.
- `ORDER BY score DESC`처럼 별칭으로 정렬하면 플래너가 HNSW 인덱스를 쓰지 않아, `ORDER BY embedding <=> :query`로 연산자를 직접 쓰도록 바꿨습니다.

**공통 — 2단계 조회 (`SearchResultAssembler`)**

1. native SQL로 `(id, score)`만 정렬해서 가져오고
2. 그 ID로 작성자까지 fetch join해서 다시 조회합니다.

처음부터 JOIN하면 점수 정렬이 깨지고 N+1이 생겨서 이렇게 나눴습니다. 페이지네이션은 `(lastScore, lastId)` 커서 방식이고, `size + 1`건을 조회해 count 쿼리 없이 다음 페이지 여부를 판단합니다.

**임베딩 생성 파이프라인**

```
게시글 생성/수정 → 커밋 → EmbeddingEvent (AFTER_COMMIT, @Async)
  → Spring AI 임베딩 생성 → native UPDATE로 벡터 저장
  → 실패 시 embedding_failed_at 기록 → 관리자 백필 API가 rate limit을 지키며 재처리
```

검색어는 같은 단어가 반복되지만 게시글 본문은 한 번만 쓰입니다. 그래서 Caffeine 캐시(500건, 1시간)는 **검색어 임베딩에만** 쓰고, 본문 임베딩은 캐시를 거치지 않게 메서드를 나눴습니다(`embed()` / `embedWithoutCache()`).

#### 트레이드오프

Elasticsearch를 새로 두지 않고 **기존 PostgreSQL 확장(pg_trgm, pgvector)**으로 해결했습니다. 검색 서버를 하나 더 운영하는 비용과, 백엔드 2명이라는 개발 인원을 고려했습니다. 대신 형태소 분석 같은 검색 엔진 기능은 포기했습니다.

#### 성과

- 키워드 검색 응답 **314ms → 0.3ms** (20만 건, 3~4글자 키워드)
- 의미 검색 지원, 설정값으로 두 방식 전환
- **추가 서버 0대**
- 검색 요청마다 키워드 · 결과 수 · 응답 시간 · 결과 0건 여부를 JSON 로그로 남겨(`SearchAccessLogger`, AOP), 의미 검색으로 넘어갈 기준(데이터 1,000건 이상 + 결과 0건 비율 15% 초과)을 데이터로 판단할 수 있게 했습니다.

📄 관련 문서: [`docs/검색/`](docs/검색) — 단계별 개선 리포트 7편

---

### 5-2. 도메인 순환 참조 제거 — Facade + 도메인 이벤트

#### 문제

팔로우 기능을 추가하면서 서버가 뜨지 않았습니다(`BeanCurrentlyInCreationException`). 세 서비스가 서로를 생성자 주입하면서 고리가 생겼기 때문입니다.

```mermaid
flowchart LR
    Post["PostService<br/>(PostVisibilityAccessPolicy)"] -- "① 비밀글 열람 권한 확인<br/>팔로우했나?" --> Follow[FollowService]
    Follow -- "② 언팔로우하면<br/>그 작성자 글 스크랩 취소" --> Scrap[ScrapService]
    Scrap -- "③ 스크랩 수가 바뀌면<br/>인기도 재계산" --> Post
```

화살표 하나만 끊어도 순환은 풀리지만, 세 화살표의 성격이 달라 **각각 다르게 처리**했습니다.

#### 해결

| 화살표 | 성격 | 처리 |
|---|---|---|
| ① Post → Follow | 결과가 바로 필요한 검증 | **그대로 둠** (직접 호출) |
| ② Follow → Scrap | 하나의 사용자 행동이 두 도메인을 묶어서 움직임 | **Facade로 이동** |
| ③ Scrap → Post | 주 작업 뒤에 따라오는 부수 작업 | **도메인 이벤트로 전환** |

**② Facade — 여러 도메인을 하나의 흐름으로 묶는 작업**

"언팔로우 + 스크랩 정리"를 `FollowService` 안에 두면 FollowService가 ScrapService를 알아야 합니다. 두 서비스 위에 Facade를 두고, Facade가 순서대로 부르도록 했습니다. Facade는 아무도 주입받지 않으므로 새 순환이 생기지 않습니다.

```java
@Service
@RequiredArgsConstructor
public class FollowFacade {
    private final FollowService followService;
    private final ScrapService scrapService;

    @Transactional
    public FollowStatusResponse unfollow(Long currentUserId, Long targetUserId) {
        FollowStatusResponse response = followService.unfollow(currentUserId, targetUserId);
        scrapService.deleteScrapsByUnfollow(currentUserId, targetUserId);
        return response;
    }
}
```

**③ 도메인 이벤트 — 주 작업 뒤에 따라오는 부수 작업**

스크랩과 반응은 저장이 주 작업이고, 인기도 재계산은 그 뒤에 따라오는 일입니다. 스크랩 쪽은 재계산 결과를 받아 쓸 필요가 없으니 "바뀌었다"는 이벤트만 발행하고, 재계산은 게시글 쪽 리스너가 맡습니다.

```java
// ScrapService, PostReactionService — PostService를 주입받지 않음
scrapRepository.save(scrap);
eventPublisher.publishEvent(new PopularityRecalculationEvent(postId));

// post 도메인
@Component
public class PostPopularityEventListener {
    @EventListener   // 동기 — 같은 스레드, 같은 트랜잭션
    public void onPopularityRecalculation(PopularityRecalculationEvent event) {
        therapyPostRepository.recalculatePopularityScore(event.postId());
    }
}
```

**왜 동기 이벤트인가**

스프링 이벤트는 기본이 동기입니다. `publishEvent()`가 리스너를 같은 스레드에서 바로 호출하므로 리스너는 호출한 쪽 트랜잭션 안에서 실행됩니다. 재계산이 실패하면 스크랩 저장도 함께 롤백돼 **스크랩 수와 인기도 점수가 어긋나지 않습니다**. 코드상 의존만 끊고, 실행과 트랜잭션은 그대로 묶어 둔 구조입니다.

> 인기도 점수: `반응 수 × 30 + 스크랩 수 × 20 + 작성 시각(epoch초) / 8640`
> 정수(Long)로 계산해 인기순 커서 페이지네이션의 동등 비교에서 부동소수점 오차가 생기지 않게 했습니다.

#### 트레이드오프

이벤트는 호출 흐름이 코드에 드러나지 않습니다. `ScrapService`만 읽어서는 "다음에 인기도가 재계산된다"는 걸 알 수 없고, 리스너를 따로 찾아봐야 합니다. 그래서 이벤트는 **순환이 생기는 지점과 공통 후처리에만** 쓰고, 나머지 도메인 간 호출 42곳(약 78%)은 직접 호출로 유지했습니다.

#### 성과

- 도메인 간 순환 참조 **0건**
- 의존 규칙([4장](#도메인끼리-호출하는-규칙))을 팀 컨벤션과 `CLAUDE.md`로 공유 → 이후 순환 재발 0건
- 반응 · 스크랩 수와 게시글 인기도 점수 정합성 유지

---

### 5-3. 실시간 알림과 SSE 서버 분리 — 6,268(OOM) → 20,000 연결

> t3.small, 힙 768MB, Tomcat과 Netty를 같은 조건으로 직접 설계한 부하 테스트

#### 알림이 만들어지는 흐름

```mermaid
flowchart TB
    A["댓글 · 반응 · 스크랩 · 팔로우 · 쪽지 · 인증 결과"] -->|"publishEvent(NotificationEvent)"| B
    B["NotificationEventListener<br/>AFTER_COMMIT + @Async(notificationExecutor)"]
    B --> C["NotificationService.createNotifications()<br/>DB 저장 · REQUIRES_NEW · @Retryable 3회"]
    C --> D{"Redis 발행 성공?"}
    D -- 예 --> E["RedisNotificationPublisher<br/>sse:notifications:{receiverId}"]
    E --> F["SSE 서버 (Netty)<br/>사용자별 채널 구독 → 브라우저 전송"]
    D -- "아니오 (Redis 장애)" --> G["로컬 SseEmitter로 직접 전송 (폴백)"]
```

- **커밋 이후에만 발송** — `@TransactionalEventListener(AFTER_COMMIT)`라서 댓글 저장이 롤백되면 알림도 나가지 않습니다.
- **본 요청과 분리** — `@Async` 전용 스레드풀에서 처리해, 알림이 느려도 댓글 작성 응답은 기다리지 않습니다.
- **저장은 독립 트랜잭션** — 알림 저장은 `REQUIRES_NEW` + `@Retryable`(3회, 500ms 간격)로 처리하고, 실패 원인별로 Micrometer 카운터(`notification.failure{cause}`)를 남깁니다.
- **사용자별 채널** — 수신자마다 `sse:notifications:{userId}` 채널로 발행해, SSE 서버는 자기에게 연결된 사용자의 채널만 구독합니다.
- **Redis 장애 대비** — 발행이 실패하면 API 서버의 로컬 `SseEmitter`로 직접 보냅니다. `notification.redis-pubsub.enabled=false`면 Pub/Sub 빈이 만들어지지 않고 로컬 방식으로만 동작합니다.

로컬 SSE(`SseEmitterRepository`)는 `userId → (emitterId → SseEmitter)` 중첩 `ConcurrentHashMap`으로 한 사용자의 여러 탭(최대 5개)을 지원하고, 30초 하트비트로 끊긴 연결을 정리합니다. 최근 알림 50건을 캐시해 두고 재연결 시 `Last-Event-ID` 이후 것을 다시 보냅니다.

#### 문제 — Tomcat에서 SSE 연결이 메모리를 너무 많이 씀

SSE는 연결을 몇 시간씩 열어 둡니다. Tomcat(`SseEmitter`)에서는 연결이 살아 있는 동안 서블릿 스펙상 Request 객체와 그에 딸린 버퍼를 버릴 수 없어, **연결당 힙을 약 103KB** 차지했습니다. 부하 테스트에서 **6,268 연결에 OOM**으로 서버가 죽었습니다.

#### 해결 — SSE 전송 계층만 Netty로 분리

SSE 전송만 WebFlux(Netty) 서버로 떼어냈습니다. Netty는 요청을 파싱한 뒤 버퍼를 바로 풀에 반납하므로 **연결당 힙이 약 27KB**로 줄었습니다.

| 항목 | Tomcat (`SseEmitter`) | Netty (WebFlux) |
|---|---|---|
| 최대 동시 연결 | **6,268에서 OOM** | **20,000 유지, 실패 0건** |
| 연결당 힙 증가분 | 약 103KB | 약 27KB |
| 부하 시 스레드 수 | 219 | 19 |

> 측정 환경: AWS EC2 t3.small(2 vCPU / 2GB), 힙 `-Xmx768m`(두 서버 동일), JDK 17, G1 GC.
> 실제 운영 트래픽에서 난 장애가 아니라, 타겟 사용자 규모를 기준으로 직접 설계한 부하 테스트에서 확인한 결과입니다.

스레드 수(219 → 19)는 스레드 모델 차이(요청당 스레드 vs 이벤트 루프)에서, 메모리(103KB → 27KB)는 연결을 유지하는 동안 객체를 들고 있는 방식의 차이에서 나온 결과입니다.

#### 트레이드오프

API 서버 전체를 WebFlux로 바꾸지 않고 **SSE만 분리**했습니다. 전체를 바꾸려면 JPA(블로킹 I/O)를 R2DBC로 바꾸거나 블로킹 호출을 별도 스레드로 빼야 해서 18개 도메인을 거의 다 고쳐야 했습니다. 기존 JPA 코드는 그대로 두는 대신 **서버 1대가 늘고, Redis를 거치는 구조**를 감수했습니다.

#### 성과

- 동시 연결 **6,268(OOM) → 20,000, 실패 0건** (약 3.2배)
- 연결당 힙 **74% 감소**, 부하 시 스레드 **219 → 19**

---

### 5-4. 팔로우와 게시글 공개 범위

치료사만 팔로우 대상이 될 수 있고, 게시글마다 공개 범위를 고를 수 있습니다. 공개 범위 판단은 `PostVisibilityAccessPolicy` 한 곳에 모아, 게시글 조회 · 반응 · 스크랩 · 댓글이 모두 같은 규칙을 씁니다.

| 공개 범위 | 볼 수 있는 사람 | 목록 · 검색 노출 |
|---|---|---|
| `PUBLIC` | 모두 | O |
| `PRIVATE` | 치료사 이상 | O — 일반 사용자에게는 미리보기를 가리고 `accessLocked=true`로 표시 |
| `FOLLOWERS_ONLY` | 작성자를 팔로우한 사람 | 팔로잉 피드에서만 |
| `VERIFIED_FOLLOWERS_ONLY` | 팔로우한 **치료사** | 팔로잉 피드에서만 |

- 작성자 본인은 항상 볼 수 있습니다.
- 관리자도 팔로워 공개 글은 팔로우해야 볼 수 있게 해 규칙을 단순하게 유지했습니다. 관리 목적의 접근이 필요하면 별도 관리자 API로 분리하기로 했습니다.
- 언팔로우하면 그 작성자 글에 걸어 둔 스크랩을 함께 정리합니다(`FollowFacade`, [5-2](#5-2-도메인-순환-참조-제거--facade--도메인-이벤트)).
- 팔로우하면 대상에게 알림이 갑니다.

---

### 5-5. 1:1 쪽지

- **양쪽이 따로 지우는 soft delete** — `deleted_by_sender` / `deleted_by_receiver` 플래그를 두어, 한쪽이 지워도 상대 보관함에는 남습니다. 둘 다 지우면 `deleted_at`이 채워져 정리 대상이 됩니다.
- **받은함 · 보낸함 · 안 읽은 쪽지** 조회마다 조건부 partial index를 걸어 지워진 행을 스캔에서 뺐습니다.
- 자기 자신에게 보내는 쪽지는 애플리케이션 검증과 DB `CHECK (sender_id != receiver_id)` 제약으로 두 번 막습니다.
- **관리자 전체 발송** — 같은 발송 건을 `broadcast_id`(UUID)로 묶어 추적합니다.
- 쪽지를 받으면 `NEW_MESSAGE` 알림이 실시간으로 갑니다.

---

## 6. 팀이 함께 만든 기능

아래 기능은 다른 백엔드 팀원과 함께 만들었거나 팀원이 주로 담당했습니다. 구조를 이해하는 데 필요한 만큼만 정리합니다.

### 인증 — JWT + Refresh Token Family Rotation

- Access Token: JWT HS256, 30분.
- Refresh Token: JWT가 아닌 랜덤 문자열(48바이트). DB에는 SHA-256 해시만 저장하고, 원본은 HttpOnly Secure 쿠키로만 전달합니다.
- 같은 기기의 토큰을 `token_family`로 묶고, 이미 폐기된 토큰으로 재발급 요청이 오면 탈취로 보고 family 전체를 폐기합니다.
- 로그인 10회 실패 시 30분 잠금(Redis). 이메일 존재 여부와 상관없이 같은 응답을 줘 계정 존재 여부가 드러나지 않게 했습니다.

### 피드 — 커서 페이지네이션

- 최신순은 `(createdAt, id)`, 인기순은 `(popularityScore, id)` 커서를 씁니다.
- `size + 1`건을 조회해 count 쿼리 없이 다음 페이지 여부를 판단합니다.
- 반응 · 댓글 수를 게시글마다 따로 세던 N+1을 `IN` 배치 쿼리로 바꿔 요청당 쿼리를 **43개 → 4개**, p95를 **345ms → 50ms**로 줄였습니다(k6, 게시글 10만 · 반응 700만 건).

### AI 자동 댓글 — RAG

1. 게시글 본문을 Gemini 임베딩으로 변환
2. 지식베이스에서 유사 청크 검색 (top 5)
3. 유사도가 충분하면 근거를 넣어(RAG), 부족하면 일반 조언으로 댓글 초안 생성
4. 관리자가 승인하면 AI 계정으로 실제 댓글 등록

외부 API 오류는 1분 → 5분 → 30분 간격으로 재시도하고, 기능 on/off는 `feature_flags` 테이블로 재배포 없이 바꿉니다. 지식 문서는 PDF 추출 → 1,000자 청킹(200자 겹침) → 임베딩 순으로 적재합니다.

### 사용자 행동 분석

조회 · 반응 · 스크랩 · 댓글 · 다운로드를 `user_events`에 쌓고, 이 테이블은 월별 RANGE 파티션으로 나눕니다. 매시간 게시글별 통계를, 매일 치료사 전문성 점수를 집계합니다.

### 구인공고

마감 여부를 컬럼에 저장하지 않고 마감일로 계산합니다. 상시 모집은 마감일을 `9999-12-31`로 두고, 모집 중 목록은 마감 임박순, 마감 목록은 최근 마감순으로 서로 다른 방향의 커서를 씁니다.

---

## 7. 패키지 구조

모든 도메인이 같은 계층 구조를 따릅니다.

```
src/main/java/com/therapyCommunity_Vol1/backend
├── {domain}/
│   ├── controller/      # REST API
│   ├── service/         # 비즈니스 로직, 트랜잭션 경계
│   ├── repository/      # Spring Data JPA (해당 도메인 안에서만 사용)
│   ├── domain/          # 엔티티, enum
│   ├── dto/             # 요청/응답 DTO (엔티티를 그대로 응답하지 않음)
│   └── event/           # 도메인 이벤트와 리스너
│
├── post/service/search/       # 검색 전략 (5-1)
│   ├── PostSearchStrategy.java
│   ├── GinTrigramSearchStrategy.java
│   ├── PgVectorSearchStrategy.java
│   ├── SearchResultAssembler.java
│   ├── EmbeddingService.java
│   └── EmbeddingBackfillService.java
├── post/event/                # 인기도 · 임베딩 이벤트 (5-1, 5-2)
├── follow/service/FollowFacade.java   # (5-2)
├── notification/              # 알림, SSE, Redis 발행 (5-3)
│   ├── event/NotificationEventListener.java
│   ├── event/RedisNotificationPublisher.java
│   └── sse/SseEmitterRepository.java
├── message/                   # 1:1 쪽지 (5-5)
├── application/mypage/        # MyPageFacade
└── global/
    ├── config/      # AsyncConfig(스레드풀 5개), RedisConfig, S3Config ...
    ├── security/    # JWT 필터, SecurityConfig
    ├── cache/       # 유저 캐시, 로그인 시도 제한, 조회수 중복 방지
    ├── exception/   # ErrorCode, GlobalExceptionHandler
    └── logging/     # 검색 접근 로그 (AOP)

src/main/resources/db/migration/   # Flyway V1 ~ V52
```

---

## 8. 테스트

테스트 파일 82개, 테스트 메서드 498개를 세 층으로 나눴습니다.

- **통합** (`@SpringBootTest`) — 트랜잭션 · 동시성이 핵심인 시나리오 (쪽지 동시성, 알림 재시도 등)
- **슬라이스** (`@DataJpaTest`, MockMvc) — 커서 쿼리, 컨트롤러 검증
- **단위** (Mockito) — 서비스 로직, 도메인 규칙, 검색 전략

테스트 DB는 H2 PostgreSQL 호환 모드를 쓰고, OpenAI 같은 외부 API는 자동 설정에서 제외해 격리합니다. 테스트에서는 `notification.redis-pubsub.enabled=false`로 Redis 없이 돌아갑니다.

```bash
# 프로젝트 루트, 로컬 터미널
./gradlew test
```

알림은 E2E 스크립트로 실제 SSE 수신까지 확인합니다.

```bash
# 로컬 터미널 (Docker로 PostgreSQL · Redis 실행 상태)
bash verify/notification-e2e/run-e2e.sh
```

---

## 9. 실행 방법

```bash
# 로컬 터미널, 프로젝트 루트

# 1. 인프라 실행 (PostgreSQL 16 + pgvector, Redis 7)
cp .env.example .env
docker compose up -d

# 2. 애플리케이션 실행
./gradlew bootRun --args='--spring.profiles.active=local'

# 3. 빌드
./gradlew clean build
```

- Swagger UI: http://localhost:8080/swagger-ui/index.html
- 검색 방식 전환: `app.search.strategy=gin`(기본) / `pgvector`

---

## 10. 배포와 운영

### CI/CD

`main` 푸시 → 스테이징, `deploy` 푸시 → 프로덕션.
GitHub Actions가 OIDC로 AWS 권한을 받아 ECR에 이미지를 올리고, SSM Run Command로 EC2에서 배포합니다. 새 컨테이너를 8081 포트에 먼저 띄워 `/actuator/health`를 통과하면 8080과 교체하는 방식으로 배포 중 끊김을 없앴습니다. 시크릿은 AWS Secrets Manager · SSM Parameter Store에서 주입합니다.

### 모니터링

- **Prometheus** (`/actuator/prometheus`) — SSE 연결 수(`sse.*`), 알림 실패 원인(`notification.failure{cause}`), 스레드풀 포화(`async.executor.caller_runs{executor}`), 벡터 검색 점수 분포
- **Sentry** — 5xx 예외 자동 수집
- **검색 접근 로그** — 검색어 · 결과 수 · 응답 시간 · 결과 0건 여부 (일별 롤링 30일)
- **헬스 체크** — DB · Redis 장애가 앱 재시작 반복으로 번지지 않도록 DB/Redis 인디케이터는 헬스 체크에서 뺐습니다.

### Redis 장애 대비

모든 Redis 연동은 실패 시 DB 직접 조회나 기능 허용으로 넘어갑니다. 유저 캐시는 TTL에 무작위 값을 더해(1800 + 0~300초) 한꺼번에 만료되지 않게 하고, 없는 유저는 60초 동안 null로 캐시해 같은 조회가 DB로 몰리지 않게 했습니다.

---

## 11. 문서 안내

| 폴더 | 내용 |
|---|---|
| [`docs/아키텍처/`](docs/아키텍처) | 설계 결정(ADR), 컨벤션, 알림 · 팔로우 · 공개 범위 설계, Redis Pub/Sub 전환 |
| [`docs/검색/`](docs/검색) | 검색 개선 단계별 리포트 (word_similarity 전환, LOWER 제거 등) |
| [`docs/성능/`](docs/성능) | k6 시나리오 4종, 커넥션 풀 · 스레드 튜닝, 측정 결과 |
| [`docs/API명세/`](docs/API명세) | API 명세, 피드 · SSE 연동 가이드, OpenAPI |
| [`docs/학습/`](docs/학습) | 커서 피드, 관련도 검색 트러블슈팅, SSE 멀티 서버 등 학습 노트 |
| [`docs/운영/`](docs/운영) | 서버 점검 런북, 브랜치 운영 가이드 |
