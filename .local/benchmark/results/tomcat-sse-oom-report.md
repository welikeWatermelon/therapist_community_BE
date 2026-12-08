---
title: Tomcat SSE OOM 분석 보고서
tags: [local/benchmark/results, sse, tomcat, oom]
created: 2026-12-08
updated: 2026-12-08
---

# Tomcat SSE OOM 분석 보고서

## 요약

Spring Boot 내장 Tomcat의 `SseEmitter` 기반 SSE 구현은 **연결당 ~96KB의 힙 메모리**를 소비하며,
Xmx768m 환경에서 약 **6,000 연결 시 OutOfMemoryError**가 발생한다.
이는 Tomcat이 SSE 연결마다 Servlet 요청 객체 전체를 힙에 유지하는 구조적 한계에 기인한다.

## 테스트 환경

| 항목 | 값 |
|------|-----|
| SUT (System Under Test) | EC2 t3.small (2 vCPU, 2GB RAM) |
| Load Generator | EC2 t3.medium (2 vCPU, 4GB RAM) |
| JVM | Eclipse Temurin 17 (JDK) |
| Heap 설정 | `-Xms256m -Xmx768m` |
| 프레임워크 | Spring Boot 3.5.10 + Tomcat (내장) |
| SSE 구현 | `SseEmitter` (Servlet 기반) |
| 모니터링 | JFR (Java Flight Recorder) + `jcmd GC.class_histogram` |
| 네트워크 | 동일 VPC 내 Private IP 통신 |

## 테스트 방법

### 1차 테스트 (OOM 재현)

- JVM 기본 힙 (~1.86GiB), JFR 미적용
- k6로 SSE 연결을 7,000까지 점진 증가 (ramp: 0→7000, 2분)
- **결과**: 6,134~6,177 연결 도달 시 OOM → JVM 즉시 종료 (`-XX:+ExitOnOutOfMemoryError`)

### 2차 테스트 (힙 분석)

- Xmx768m, JFR 활성화
- k6로 SSE 연결 5,500개 유지 (OOM 직전 수준)
- 연결 유지 상태에서 힙 히스토그램, 힙 정보, 스레드 수 수집
- JFR recording dump

## 결과

### 1차 테스트: OOM 발생 지점

```
< OOM 발생 시점 docker stats >
CONTAINER    CPU %    MEM USAGE / LIMIT    MEM %
backend      142%     1.955GiB / 1.936GiB  100.98%

k6 output:
  connected: 6134 / failed: 866
  sse_connections: 6177 (peak)
```

- **6,134~6,177 연결**에서 OOM 발생
- JVM이 `ExitOnOutOfMemoryError`로 즉시 종료되어 JFR 데이터 유실

### 2차 테스트: 힙 히스토그램 분석

5,500 연결 유지 상태에서 `jcmd GC.class_histogram` 수집:

```
 num     #instances   #bytes    class name
----------------------------------------------
   1:       475950   336836368  [B          (byte[])
   2:        28156   181544800  [C          (char[])
   3:       335504    16104192  o.a.tomcat.util.buf.ByteChunk
  16:       104500     2508000  o.a.tomcat.util.http.MimeHeaderField
  26:         5500     1144000  o.a.coyote.Request
  27:         5500     1012000  o.a.catalina.connector.Request
  29:         5500      968000  o.a.tomcat.util.net.NioEndpoint$NioSocketWrapper
```

### 힙 사용량

```
jcmd GC.heap_info:
  Heap Usage = 681,889 KB / 786,432 KB (86.7%)

  - Eden:      14,195 KB / 279,040 KB  (5.09%)
  - Survivor:   7,021 KB /  34,816 KB  (20.17%)
  - Old Gen:  660,672 KB / 472,576 KB  (139.8%)  <- Full GC로도 회수 불가
```

### 스레드 수

```
Thread count: 237
```

## 원인 분석

### 연결당 메모리 구조

Tomcat은 SSE long-lived 연결마다 **Servlet 요청 처리 파이프라인 전체**를 힙에 유지한다:

| 객체 | 인스턴스 수 | 연결당 크기 | 역할 |
|------|------------|-----------|------|
| `coyote.Request` | 5,500 | 208B | Tomcat 내부 HTTP 요청 |
| `connector.Request` | 5,500 | 184B | Servlet API 요청 래퍼 |
| `NioSocketWrapper` | 5,500 | 176B | NIO 소켓 버퍼 관리 |
| `MimeHeaderField` | 104,500 (19/conn) | 456B | HTTP 헤더 (Authorization, Cookie 등) |
| `ByteChunk` | 335,504 (61/conn) | 2,928B | 요청/응답 바이트 버퍼 |
| `byte[]` | 475,950 | ~61KB/conn | 실제 버퍼 데이터 |
| `char[]` | 28,156 | ~33KB/conn | 문자열 버퍼 |

**연결당 총 메모리: ~96KB**

### 핵심 문제

```
총 힙 사용량 = 5,500 x 96KB = 528MB (힙의 ~69%)
+ JVM 내부 + Spring Context + 기타 = 681MB (86.7%)
```

1. **Servlet 모델의 구조적 한계**: Tomcat은 HTTP 요청이 완료될 때까지 `Request` 객체 전체를 유지한다. SSE는 연결이 종료되지 않으므로 이 객체들이 **영구적으로 힙을 점유**한다.

2. **Old Gen 포화**: 660MB / 472MB = 139.8%. Full GC로도 회수 불가능한 live object가 Old Generation을 초과한다. 이는 SSE 연결 객체가 long-lived이므로 Young Gen에서 Old Gen으로 promotion된 후 GC 대상이 되지 않기 때문이다.

3. **선형 증가**: 연결 수에 정비례하여 메모리가 증가한다. 연결당 96KB x 8,000 연결 = 768MB = Xmx 전체.

### OOM 발생 임계점 계산

```
가용 힙 (Xmx768m)                     = 768 MB
JVM 내부 + Spring Context + Redis 등    = 150 MB
SSE 연결 가용 메모리                     = 618 MB
연결당 메모리                            = 96 KB

이론적 최대 연결 = 618MB / 96KB = 6,594
실측 OOM 발생 지점                      = 6,134~6,177 (93% 도달)
```

이론값과 실측값의 차이(~400 연결)는 GC 오버헤드, JIT 컴파일, 임시 객체 등에 의한 것이다.

## 결론

| 항목 | 값 |
|------|-----|
| **문제** | Tomcat `SseEmitter` 연결당 ~96KB 힙 메모리 소비 |
| **원인** | Servlet 요청 객체(`coyote.Request`, `connector.Request`, NIO 버퍼)가 SSE 연결 동안 힙에 상주 |
| **증거** | 힙 히스토그램에서 5,500개 SSE 연결 = 5,500개 `coyote.Request`/`connector.Request`/`NioSocketWrapper` 인스턴스 |
| **OOM 임계점** | Xmx768m 기준 ~6,100 연결, Xmx1.86g 기준 ~6,200 연결 |
| **해결 방향** | Netty 기반 WebFlux `ServerSentEvent`로 전환 — Netty는 연결당 소켓 버퍼만 유지 (EventLoop 모델) |

## 정정 사항

> 이후 [[Tomcat vs Netty SSE 비교 보고서]]에서 동일 조건(Xmx768m, Node `sse-load.js`)으로 재측정한 결과:
> - "연결당 ~96KB"는 `byte[]`+`char[]` 버퍼만 집계한 값이다. Tomcat 내부 객체(ByteChunk, CharChunk, MessageBytes 등)를 포함한 **전체 live heap 증가분은 연결당 약 117KB**다.
> - OOM 임계점은 Xmx768m에서 **6,041 연결**로 재현되어, "약 6,000"이라는 결론은 유효하다.
> - Old Gen "660,672KB / 472,576KB = 139.8%"는 사용량이 용량을 초과할 수 없으므로 **표기 오류**로 보인다. 재측정에서는 해당 수치를 사용하지 않았다.

## 한계

- t3.small 단일 인스턴스 기준이며, 프로덕션 스펙과 다를 수 있다
- k6 부하 생성기의 SSE 연결은 실제 브라우저 연결과 프로토콜 동작이 다를 수 있다
- 2차 테스트는 OOM 직전(86.7%)에서 측정한 스냅샷이며, GC 압력 하의 동적 변화는 미포함

## 관련 문서

- [[Tomcat vs Netty SSE 비교 보고서]] — 재측정 및 Netty 비교
- [[Netty SSE 20,000 연결 벤치마크 보고서]] — Netty 측정 결과
- [[SSE Benchmark Tools]] — 부하 테스트 도구 모음
