---
title: Netty SSE 20,000 연결 벤치마크 보고서
tags: [local/benchmark/results, sse, netty]
created: 2026-12-08
updated: 2026-12-08
---

# Netty SSE 20,000 연결 벤치마크 보고서

## 요약

- Netty(WebFlux) SSE 서버는 **Xmx768m에서 20,000 연결을 3분 10초 동안 드롭 0건으로 유지**했다. Full GC 직후 live heap은 593MB(힙 상한의 73.6%)였다.
- 연결당 live heap은 **약 28.7KB**였다(10k·20k 두 번 측정, 28,798B / 28,690B).
- **Xmx512m에서는 20,000을 버티지 못했다.** 16,486 연결까지는 정상 응답했고, 그 뒤 Full GC가 반복되면서 응답이 멈췄고, 약 2분 40초 뒤 `OutOfMemoryError: Java heap space`로 종료됐다(서버 로그 기준 최대 17,744 연결).
- 프롬프트의 성공 기준(Xmx512m, 힙 80% 이하)은 **충족하지 못했다.** 같은 힙(Xmx768m)으로 비교하면 Tomcat 한계 6,041 대비 20,000 이상(3.3배 이상)이다.

## 테스트 환경

| 항목 | 값 |
|------|-----|
| SUT | EC2 t3.small (2 vCPU, 2GB RAM, swap 없음), 172.31.11.19 |
| Load Generator | EC2 t3.medium (2 vCPU, 4GB RAM), 172.31.43.120 |
| 네트워크 | 같은 VPC Private IP, Nginx 없이 8081 직접 호출 |
| JVM | Eclipse Temurin 17.0.21.1 **JDK** 이미지(`sse-netty:bench-jdk`, 측정을 위해 jcmd가 있는 JDK로 교체. jar는 기존 `sse-netty:bench`와 동일) |
| 힙 | `-Xms256m -Xmx512m` 또는 `-Xmx768m`, `-XX:+ExitOnOutOfMemoryError` |
| 관측 옵션 | `-XX:NativeMemoryTracking=summary`, `-Xlog:gc*` |
| 함께 떠 있던 컨테이너 | builders-redis, builders-db. builders-backend는 Xmx512m 실행 때는 켜져 있었고, Xmx768m 실행 때는 Tomcat 측정 조건과 맞추려고 껐다 |
| 커널 | SUT `somaxconn=65535`, `tcp_max_syn_backlog=65535`, `netdev_max_backlog=16384` / loadgen `ip_local_port_range=1024 65535` (테스트 후 원래 값으로 복구) |
| 토큰 | userId 1~20,000, role=THERAPIST, HS256, TTL 24h (기존 6h 토큰이 만료되어 재발급) |

## 테스트 방법

| 실행 | 도구 | 힙 | 목표 | 램프업 | 유지 |
|------|------|----|------|--------|------|
| netty-k6-2k | k6 (ramping-vus, SharedArray) | 512m | 2,000 | 30s | 60s |
| netty-k6-10k | k6 | 512m | 10,000 | 60s | 120s |
| netty512-node-20k | Node `sse-load.js` | 512m | 20,000 | 100개/0.6s (약 2분) | 종료까지 |
| netty768-node-20k | Node `sse-load.js` | 768m | 20,000 | 100개/0.6s (약 2분) | 약 3분 |

- 연결 수의 기준은 서버 게이지 `sse_active_connections`로 했다. 5초 간격으로 힙, direct buffer, 스레드 수, 컨테이너 메모리·CPU, 호스트 가용 메모리를 CSV로 남겼다(`raw-2026-12-08/sut/mon-*.csv`).
- 연결을 유지하는 중에 `jcmd GC.class_histogram`(Full GC 후 live 객체), `GC.heap_info`, `VM.native_memory summary`, `Thread.print`를 수집했다(`snap-*`).
- 연결당 메모리 = (부하 중 live heap − 0연결 live heap) ÷ 연결 수.
- **k6는 10k까지만 썼다.** 10k에서 k6 프로세스 RSS가 1,744MB였고, 20k면 약 3.5GB가 필요해서 loadgen(가용 약 3.3GB)에 들어가지 않는다. 20k는 소켓만 잡는 Node 도구(RSS 약 256MB)로 측정했다.

## 결과

### 1. 연결당 메모리

| 측정 | 0연결 live heap | 부하 중 live heap | 연결 수 | 연결당 |
|------|----------------|------------------|--------|-------|
| Xmx512m, k6 10k | 19,276,440 B | 307,258,376 B | 10,000 | **28,798 B** |
| Xmx768m, Node 20k | 19,292,280 B | 593,099,672 B | 20,000 | **28,690 B** |

20k live heap 상위 객체 (`snap-netty768-node-20k/class_histogram.txt`):

```
 num   #instances     #bytes  class name
   1:     311033  107153608  [Ljava.lang.Object;
   2:     100397   48609728  [Ljava.util.concurrent.ConcurrentHashMap$Node;
   3:     668424   48537672  [B
   4:      80000   33920000  reactor.util.concurrent.SpscArrayQueue   (연결당 4개)
   5:     481341   15402912  java.util.concurrent.ConcurrentHashMap$Node
   6:     220000   14080000  reactor.core.publisher.FluxOnErrorResume$ResumeSubscriber (연결당 11개)
```

연결당 메모리의 대부분은 Netty 소켓이 아니라 **Reactor 구독 체인**(`Flux.merge(heartbeat, redisStream)` + `concat`)과 **연결마다 거는 Redis 채널 구독**(`listenerContainer.receive(...)`의 ConcurrentHashMap)이다.

### 2. Xmx768m, 20,000 연결

| 항목 | 값 |
|------|-----|
| 20,000 도달 | 10:55:02 (KST) |
| 20,000 유지 | 10:55:02 ~ 10:58:12, 3분 10초, 5초 샘플 32개 모두 20,000 |
| 연결 드롭 | 0건 (서버 게이지, loadgen ESTABLISHED 모두 20,000 유지) |
| live heap (Full GC 후) | 593MB / 768MiB 상한 = **73.6%** |
| 자연 발생 Full GC | 0회 (로그의 Full GC 2회는 모두 jcmd가 일으킨 `Heap Inspection Initiated GC`) |
| Young GC 최대 정지 | 120ms |
| 스레드 | 34개 |
| 컨테이너 메모리 | 1.08GiB |
| 호스트 가용 메모리 최저 | 214MB |
| 알림 전달 확인 | 20k 유지 중 `redis-cli publish sse:notifications:{1,5000,10000,15000,20000}` → 5건 모두 수신 |

### 3. Xmx512m, 20,000 시도 (실패)

```
10:47:23  6,199 연결  heap 326MB  컨테이너 728MiB
10:47:51 10,800 연결  heap 417MB  컨테이너 768MiB
10:48:25 16,486 연결  heap 491MB  컨테이너 798MiB   ← 마지막 정상 응답
10:48:33 이후        actuator 응답 없음, CPU 150~185% (Full GC 반복)
10:51:10            Terminating due to java.lang.OutOfMemoryError: Java heap space
```

- loadgen 쪽 기준 connect 이벤트 수신은 최대 17,744건이다.
- 이론 한계: (512MiB − 19MB) ÷ 28.7KB ≈ 18,000. live 객체가 힙을 다 채우기 전에 GC가 먼저 따라가지 못해, 실제로는 16,500 근처에서 응답이 멈췄다.
- 이때 builders-backend가 함께 떠 있어서 호스트 가용 메모리가 48MB까지 내려갔다. 다만 컨테이너가 커널 OOM-killer가 아니라 **JVM 힙 OOM으로 종료**됐으므로(dmesg OOM 0건, `OOMKilled=false`) 한계 원인은 힙이다.

### 4. 10,000 연결 (k6, Xmx512m)

- 10:44:01 ~ 10:45:58 동안 10,000 유지, 드롭 0건.
- live heap 307MB(Xmx512m의 57%), 컨테이너 784MiB, 스레드 34개.

## Tomcat vs Netty

자세한 비교는 [[Tomcat vs Netty SSE 비교 보고서]] 참고.

| 항목 | Tomcat (Xmx768m) | Netty (Xmx768m) |
|------|------------------|-----------------|
| 한계 연결 | **6,041에서 OOM** | **20,000 유지** (이론상 약 27,000) |
| 연결당 live heap | 117.4KB | 28.7KB |
| 스레드 | 234 | 34 |

## 결론

- 같은 힙(768m)과 같은 서버에서 Tomcat은 6,041 연결에서 OOM이 났고, Netty는 20,000 연결을 드롭 없이 유지했다. **동시 연결 3.3배 이상, 연결당 힙 약 4.1배 절감**이다.
- 다만 Netty도 연결당 약 28.7KB를 쓰기 때문에, **Xmx512m에서는 약 16,500 연결이 한계**다. "512MB로 20,000"은 성립하지 않는다.
- 더 줄일 여지: 연결마다 Redis 채널을 따로 구독하는 구조(ConcurrentHashMap, Reactor 체인)가 메모리의 대부분이다. 한 채널로 받아서 서버 안에서 userId로 분배하면 연결당 비용을 더 낮출 수 있을 것으로 보이지만, 아직 측정하지 않았다.

## 한계

- 부하 도구가 섞여 있다: 2k·10k는 k6, 20k는 Node. k6는 loadgen 메모리 한계로 20k를 측정할 수 없었다.
- 유지 시간은 약 3분이다. 장시간(수 시간) 유지 시의 메모리 누수 여부는 확인하지 않았다.
- 연결은 유지만 했고, 알림 부하(초당 다수 publish)는 5건 전달 확인 수준이다.
- NMT와 GC 로그 옵션을 켠 상태라 약간의 오버헤드가 있다. Tomcat 재측정에도 같은 옵션을 켰다.
- Xmx512m 실행의 GC 로그는 측정 중 실행한 jcmd가 `JAVA_TOOL_OPTIONS`의 `-Xlog` 설정을 물려받아 같은 파일을 덮어써서 남지 않았다. 이후 실행부터 옵션을 `JDK_JAVA_OPTIONS`로 옮겨 해결했다.

## 원본 데이터

`raw-2026-12-08/` 아래

- `sut/mon-*.csv`: 5초 간격 서버 지표
- `sut/snap-*/`: class_histogram, heap_info, nmt, threads, docker_stats
- `sut/gc-netty768-node-20k.log`, `sut/log-netty*.txt`
- `loadgen/out-*.txt`, `loadgen/lg-*.csv`: 부하 도구 출력과 loadgen 자원
- `sut/start-netty.sh`, `sut/monitor.sh`, `sut/snapshot.sh`, `loadgen/sse-k6.js`: 실행 스크립트
- `_scratch/`: 스크립트 점검용 파일과 만료 토큰으로 401이 난 첫 실행 기록 (분석에는 사용하지 않음)

## 관련 문서

- [[SSE 벤치마크 진행 기록 (2026-12-08)]] (명령어, 결과, 판단을 순서대로 정리)
- [[Tomcat SSE OOM 분석 보고서]]
- [[Tomcat vs Netty SSE 비교 보고서]]
- [[SSE Benchmark Tools]]
