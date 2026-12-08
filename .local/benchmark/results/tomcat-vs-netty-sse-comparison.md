---
title: Tomcat vs Netty SSE 비교 보고서
tags: [local/benchmark/results, sse, tomcat, netty]
created: 2026-12-08
updated: 2026-12-08
---

# Tomcat vs Netty SSE 비교 보고서

## 요약

같은 서버(t3.small), 같은 힙(Xmx768m), 같은 부하 도구(Node `sse-load.js`), 같은 램프업 속도(100연결/0.6s)로 2026-12-08에 두 서버를 다시 측정했다.

| 항목 | Tomcat `SseEmitter` | Netty WebFlux `Flux<ServerSentEvent>` | 차이 |
|------|--------------------|---------------------------------------|------|
| 한계 동시 연결 | **6,041** (OOM 종료) | **20,000 유지** (드롭 0, 3분 10초) | **3.3배 이상** |
| 연결당 live heap | **117,435 B** | **28,690 B** | **약 4.1배 절감** |
| 이론 최대 (힙 768MiB 기준) | 약 6,400 | 약 27,400 | |
| 부하 중 스레드 | 234 (5,000 연결) | 34 (20,000 연결) | |
| 부하 중 컨테이너 메모리 | 1.10GiB (5,000 연결) | 1.08GiB (20,000 연결) | 같은 메모리로 4배 연결 |

## 측정 조건

| 항목 | Tomcat | Netty |
|------|--------|-------|
| 컨테이너 | builders-backend (풀 앱) | sse-server (SSE 전용) |
| 이미지 | Temurin 17 JDK | Temurin 17 JDK (`sse-netty:bench-jdk`) |
| 힙 | `-Xms256m -Xmx768m` | `-Xms256m -Xmx768m` |
| 관측 옵션 | NMT summary, `-Xlog:gc*` | 동일 |
| 함께 실행 | db, redis (sse-server 중지) | db, redis (backend 중지) |
| 엔드포인트 | `/api/v1/notifications/subscribe?token=` | `/subscribe?token=` |
| 토큰 | userId 1~10,000 (DB 기존 유저) | userId 1~20,000 |

- 연결당 메모리는 0연결 live heap을 빼고 계산했다. Tomcat은 풀 앱이라 기본 힙이 더 크고(53.7MB vs 19.3MB), 이 차이가 연결당 계산에 섞이지 않게 하기 위해서다.

## Tomcat 측정 결과

### 한계 (10,000 목표로 램프업)

```
11:01:33    703 연결  heap 178MB  컨테이너 702MiB  스레드 221
11:01:50  3,519 연결  heap 552MB  컨테이너 1.107GiB
11:01:59  5,189 연결  heap 714MB  컨테이너 1.12GiB
11:02:0x  connect 이벤트 기준 6,041에서 멈춤
          Terminating due to java.lang.OutOfMemoryError: Java heap space
```

### 5,000 연결 유지 중 live heap (`snap-tomcat-node-5k`)

```
 num   #instances     #bytes  class name
   1:     477976  310008144  [B                         (연결당 약 62KB)
   2:      25657  165050392  [C                         (연결당 약 33KB)
   3:     295057   14162736  o.a.tomcat.util.buf.ByteChunk
   4:     280050   13442400  o.a.tomcat.util.buf.CharChunk
   5:     275049   13202352  o.a.tomcat.util.buf.MessageBytes
Total    4579904  640845392
```

- 0연결 53,671,824B → 5,000연결 640,845,392B, 연결당 117,435B.
- `byte[]` + `char[]`만 더하면 연결당 95,012B로, 기존 보고서의 "연결당 ~96KB"와 맞는다. 기존 수치는 두 버퍼 배열만 센 값이고, Tomcat 내부 객체(ByteChunk, CharChunk, MessageBytes 등)까지 포함한 전체 증가분은 약 117KB다.
- 스레드 234개: 요청 처리 워커 200개가 모두 생성됐다.

## Netty 측정 결과

[[Netty SSE 20,000 연결 벤치마크 보고서]] 참고. 요점:

- Xmx768m: 20,000 연결 3분 10초 유지, 드롭 0, live heap 593MB(73.6%), 자연 Full GC 0회, 알림 5건 전달 확인.
- Xmx512m: 16,486 연결 이후 Full GC 반복으로 응답 불가, 이후 힙 OOM.
- 연결당 메모리 대부분은 Reactor 구독 체인과 연결마다 거는 Redis 채널 구독이다.

## 기존 Tomcat 보고서와 다른 점

[[Tomcat SSE OOM 분석 보고서]]의 내용 중 이번 재측정으로 확인·정정된 부분이다. 기존 보고서는 수정하지 않았다.

| 기존 보고서 | 이번 재측정 |
|------------|------------|
| 1차 OOM(6,134)은 "JVM 기본 힙 ~1.86GiB"로 측정했는데, 환경 표와 결론은 Xmx768m 기준으로 적혀 있음 | **Xmx768m에서 6,041 연결 OOM**으로 재현. "Xmx768m 기준 약 6,000"이라는 결론은 맞다 |
| 연결당 ~96KB | `byte[]`+`char[]` 기준 95KB로 일치. 전체 live heap 증가분 기준으로는 **117KB** |
| Old Gen 660,672KB / 472,576KB = 139.8% | 사용량이 용량보다 클 수 없으므로 표기 오류로 보인다. 이번 측정에서는 해당 수치를 쓰지 않았다 |
| 부하 도구 k6 | 이번에는 양쪽 모두 Node `sse-load.js`로 맞췄다 |

## 결론

- **"Tomcat 약 6,000 연결 OOM → Netty 20,000 연결 안정 유지 (같은 Xmx768m, t3.small)"** 는 실측으로 뒷받침된다.
- 근거가 되는 원리는 "연결당 힙 117KB → 28.7KB"다. Tomcat은 연결마다 요청 처리용 버퍼와 객체를 들고 있고, Netty는 이벤트 루프 스레드 몇 개로 모든 연결을 처리하며 연결당 남는 것은 Reactor 구독 체인 정도다.
- 주의할 점: Netty도 공짜가 아니다. Xmx512m에서는 약 16,500 연결이 한계였다. 이력서에 쓸 때는 힙 조건(768MB)을 같이 적는 것이 안전하다.

## 이력서·면접에 쓸 수 있는 문장 후보

- "SSE를 Tomcat에서 Netty(WebFlux) 별도 서버로 분리해, 같은 힙(768MB)에서 동시 연결 한계를 6,000에서 20,000 이상으로 늘렸습니다. 연결당 힙은 117KB에서 29KB로 줄었습니다."
- 면접 대비: "512MB면요?" → 약 16,500이 한계였고, 남은 메모리 대부분이 연결마다 따로 거는 Redis 채널 구독이라 다음 개선 대상으로 보고 있다.

## 한계

- t3.small 단일 인스턴스, 약 3분 유지 측정이다.
- Tomcat은 OOM이 먼저 나서 10,000 목표 중 6,041에서 끝났고, 유저 시드는 기존 10,001명을 그대로 썼다.
- Tomcat 한계 측정은 OOM 후 컨테이너가 재시작(`restart: unless-stopped`)되면서 GC 로그가 새로 쓰여 남지 않았다. 힙 근거는 5,000 연결 유지 스냅샷으로 대신한다.

## 원본 데이터

`raw-2026-12-08/` — Tomcat: `sut/mon-tomcat-node-10k.csv`, `sut/mon-tomcat-node-5k.csv`, `sut/snap-tomcat-0`, `sut/snap-tomcat-node-5k`, `sut/compose-bench.yml`, `loadgen/out-tomcat-*.txt`

## 관련 문서

- [[SSE 벤치마크 진행 기록 (2026-12-08)]] (명령어, 결과, 판단을 순서대로 정리)
- [[Tomcat SSE OOM 분석 보고서]]
- [[Netty SSE 20,000 연결 벤치마크 보고서]]
- [[SSE Benchmark Tools]]
