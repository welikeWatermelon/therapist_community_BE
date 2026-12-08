# Netty SSE 20,000 연결 벤치마크 테스트 프롬프트

## 프로젝트 배경

MelonMe는 치료사 전용 커뮤니티 플랫폼(Spring Boot 3.5, Java 17)이다.
댓글/반응 등의 이벤트 발생 시 SSE(Server-Sent Events)로 실시간 알림을 전송한다.

기존 구현은 Tomcat 내장 서버의 `SseEmitter`를 사용했으나, Tomcat은 SSE 연결마다
Servlet 요청 객체 전체(`coyote.Request`, `connector.Request`, NIO 버퍼 등)를 힙에 유지하여
**연결당 ~96KB의 힙 메모리를 소비**한다. 이로 인해 Xmx768m 환경에서 약 6,100 연결 시 OOM이 발생했다.

이 문제를 해결하기 위해 SSE 연결을 Netty(WebFlux) 기반 별도 서버로 분리하고,
API 서버와 Redis Pub/Sub(per-user 채널)로 연동하는 구조로 전환했다.

## 목적

이 벤치마크의 목적은 **이력서 포트폴리오에 쓸 성능 개선 근거**를 확보하는 것이다.
구체적으로:
1. Netty SSE 서버가 20,000 동시 연결을 OOM 없이 안정 유지할 수 있는지 검증
2. Tomcat(6,100 연결 OOM) 대비 **3배 이상 개선**되었음을 수치로 증명
3. 힙 히스토그램, docker stats, k6 결과 등 객관적 증거 수집
4. 비교 보고서를 Obsidian 형식으로 작성

## 지금까지 완료한 작업

| 단계 | 상태 | 내용 |
|------|------|------|
| Tomcat OOM 재현 | ✅ 완료 | 1차: 6,134 연결에서 OOM 발생 확인 |
| Tomcat 힙 분석 | ✅ 완료 | 2차: JFR + 힙 히스토그램으로 연결당 96KB 증명 |
| Tomcat 보고서 | ✅ 완료 | `.local/benchmark/results/tomcat-sse-oom-report.md` |
| Redis 채널 전환 | ✅ 완료 | `notification:sse` → `sse:notifications:{receiverId}` per-user 발행 |
| RedisNotificationSubscriber 제거 | ✅ 완료 | API 서버에서 SSE 수신 역할 제거 (Netty가 담당) |
| SSE 서버 코드 push | ✅ 완료 | `.local/sse-server/` git에 추가 |
| SUT 인프라 구성 | ✅ 완료 | API 서버, SSE 서버(Netty), Redis, DB 모두 실행 중 |
| 토큰 생성 | ✅ 완료 | SUT `/tmp/tokens.txt`에 20,000개 JWT 토큰 |
| **loadgen 토큰 전달** | ❌ 미완료 | SUT → loadgen 파일 전달 필요 |
| **k6 부하 테스트** | ❌ 미완료 | 20,000 연결 테스트 실행 |
| **증거 수집** | ❌ 미완료 | docker stats, 메트릭, 힙 분석 |
| **Netty 보고서** | ❌ 미완료 | 결과 보고서 작성 |
| **비교 보고서** | ❌ 미완료 | Tomcat vs Netty 최종 비교 |

## 목표

Netty(WebFlux) 기반 SSE 서버가 20,000 동시 연결을 안정적으로 유지할 수 있는지 검증한다.
Tomcat SSE에서 ~6,100 연결 시 OOM이 발생한 문제의 해결책으로, Netty SSE 서버를 분리 배포하고 동일 환경에서 테스트한다.

## 현재 상태

### 인프라 (이미 구성 완료)

| 서버 | 역할 | Public IP | Private IP | 스펙 |
|------|------|-----------|------------|------|
| SUT | 테스트 대상 | 3.34.50.114 | 172.31.11.19 | EC2 t3.small (2 vCPU, 2GB) |
| loadgen | 부하 생성 | 52.79.154.209 | 172.31.43.120 | EC2 t3.medium (2 vCPU, 4GB) |

### SUT에서 실행 중인 컨테이너

| 컨테이너 | 포트 | 설명 |
|----------|------|------|
| builders-backend | 8080 | API 서버 (Tomcat, Spring Boot) |
| sse-server | 8081 | SSE 서버 (Netty, WebFlux) — Xmx512m |
| builders-redis | 6379 | Redis 7 |
| builders-db | 55432 | PostgreSQL 16 (pgvector) |

### 토큰

- SUT의 `/tmp/tokens.txt`에 20,000개 JWT 토큰 생성 완료
- userId 1~20000, role=THERAPIST, TTL=6시간
- JWT secret: `local-dev-access-secret-min-32-chars!!`

### 아키텍처 (알림 흐름)

```
API 서버 (Tomcat:8080)
  → Redis Pub/Sub (채널: sse:notifications:{receiverId})
    → SSE 서버 (Netty:8081)
      → 클라이언트 SSE 연결
```

## 수행할 작업

### 1단계: loadgen에 토큰 전달

SUT에서 loadgen으로 토큰 파일을 전달한다. 방법 중 택일:

```bash
# 방법 A: SUT에서 HTTP 서버로 전달
# SUT에서:
cd /tmp && python3 -m http.server 9999 &

# loadgen에서:
curl http://172.31.11.19:9999/tokens.txt -o /tmp/tokens.txt
wc -l /tmp/tokens.txt  # 20000이어야 함

# SUT에서 HTTP 서버 종료:
kill %1
```

```bash
# 방법 B: loadgen에서 직접 Python으로 토큰 생성
pip3 install pyjwt 2>/dev/null; python3 -c "
import jwt, time
secret='local-dev-access-secret-min-32-chars!!'
now=int(time.time()); exp=now+21600
with open('/tmp/tokens.txt','w') as f:
    for i in range(1,20001):
        t=jwt.encode({'sub':str(i),'role':'THERAPIST','iat':now,'exp':exp},secret,algorithm='HS256')
        f.write(t+'\n')
print('Done: 20000 tokens')
"
```

### 2단계: loadgen에 k6 설치 (없는 경우)

```bash
k6 version || {
  sudo gpg -k
  sudo gpg --no-default-keyring --keyring /usr/share/keyrings/k6-archive-keyring.gpg --keyserver hkp://keyserver.ubuntu.com:80 --recv-keys C5AD17C747E3415A3642D57D77C6C491D6AC1D68
  echo "deb [signed-by=/usr/share/keyrings/k6-archive-keyring.gpg] https://dl.k6.io/deb stable main" | sudo tee /etc/apt/sources.list.d/k6.list
  sudo apt-get update && sudo apt-get install k6
}
```

### 3단계: k6 SSE 부하 테스트 스크립트

loadgen에서 `/tmp/sse-netty-test.js` 생성:

```javascript
import http from "k6/http";
import { check, sleep } from "k6";
import { Counter, Trend } from "k6/metrics";

const sseConnections = new Counter("sse_connections");
const sseConnectTime = new Trend("sse_connect_time");

const tokens = open("/tmp/tokens.txt").trim().split("\n");
const TARGET = __ENV.TARGET || "http://172.31.11.19:8081";

export const options = {
  scenarios: {
    sse_ramp: {
      executor: "ramping-vus",
      startVUs: 0,
      stages: [
        { duration: "2m", target: 20000 },   // 2분에 걸쳐 20,000 연결
        { duration: "3m", target: 20000 },   // 3분간 유지
        { duration: "30s", target: 0 },      // 정리
      ],
    },
  },
};

export default function () {
  const token = tokens[__VU % tokens.length];
  const start = Date.now();
  const res = http.get(`${TARGET}/subscribe?token=${token}`, {
    timeout: "330s",
    tags: { name: "SSE" },
  });
  const elapsed = Date.now() - start;
  sseConnectTime.add(elapsed);
  sseConnections.add(1);
  check(res, { connected: (r) => r.status === 200 });
  sleep(300);
}
```

### 4단계: SUT 모니터링 (테스트 실행 중 별도 터미널)

```bash
# 터미널 1: docker stats (5초 간격 기록)
while true; do
  echo "$(date '+%H:%M:%S') $(docker stats --no-stream --format '{{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}\t{{.MemPerc}}' sse-server)"
  sleep 5
done | tee /tmp/netty-stats.log

# 터미널 2: SSE 서버 메트릭
while true; do
  echo "=== $(date '+%H:%M:%S') ==="
  curl -s http://localhost:8081/actuator/metrics/sse.active.connections 2>/dev/null | python3 -c "import sys,json; d=json.load(sys.stdin); print(f'SSE connections: {d[\"measurements\"][0][\"value\"]}')" 2>/dev/null || echo "metric unavailable"
  sleep 10
done | tee /tmp/netty-metrics.log
```

### 5단계: 테스트 실행

```bash
# loadgen에서
k6 run /tmp/sse-netty-test.js 2>&1 | tee /tmp/netty-k6-result.txt
```

### 6단계: 테스트 완료 후 증거 수집 (SUT에서)

```bash
# SSE 서버 힙 히스토그램 (Netty는 JRE이므로 jcmd 없을 수 있음)
docker exec sse-server jcmd 1 GC.class_histogram 2>/dev/null | head -40 || echo "jcmd not available in JRE image"

# docker stats 최종 상태
docker stats --no-stream

# SSE 서버 로그
docker logs sse-server --tail 50 > /tmp/netty-server-logs.txt
```

### 7단계: loadgen에서도 20,000 연결 가능하게 설정 (필요시)

t3.medium에서 20,000 연결을 열려면 커널 파라미터 조정이 필요할 수 있다:

```bash
# loadgen에서 (테스트 전)
sudo sysctl -w net.ipv4.ip_local_port_range="1024 65535"
sudo sysctl -w fs.file-max=100000
ulimit -n 65535
```

SUT에서도:
```bash
sudo sysctl -w net.core.somaxconn=65535
sudo sysctl -w net.ipv4.tcp_max_syn_backlog=65535
```

## 성공 기준

| 항목 | 기준 |
|------|------|
| 동시 연결 | 20,000 SSE 연결 성공 |
| OOM | 발생하지 않아야 함 |
| 힙 사용량 | Xmx512m 대비 80% 이하 |
| 연결 유지 | 3분간 안정 유지, 연결 드롭 1% 이하 |

## 비교 대상 (Tomcat 결과 — 이미 측정 완료)

| 항목 | Tomcat 결과 |
|------|------------|
| 환경 | EC2 t3.small, Xmx768m |
| OOM 임계점 | ~6,100 연결 |
| 연결당 메모리 | ~96KB (힙) |
| 원인 | coyote.Request + connector.Request + NIO 버퍼가 힙에 상주 |
| 보고서 | `.local/benchmark/results/tomcat-sse-oom-report.md` |

## 보고서 작성 (테스트 후)

`.local/benchmark/results/netty-sse-benchmark-report.md`에 Obsidian 양식으로 작성:

```yaml
---
title: Netty SSE 20,000 연결 벤치마크 보고서
tags: [local/benchmark/results, sse, netty]
created: {테스트일}
updated: {테스트일}
---
```

포함할 섹션:
- 요약
- 테스트 환경
- 테스트 방법
- 결과 (k6 출력, docker stats, SSE 메트릭)
- Tomcat vs Netty 비교표
- 결론
- 한계
- 관련 문서 (`[[Tomcat SSE OOM 분석 보고서]]`, `[[SSE Benchmark Tools]]`)
