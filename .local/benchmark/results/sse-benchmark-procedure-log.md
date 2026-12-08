---
title: SSE 벤치마크 진행 기록 (2026-12-08)
tags: [local/benchmark/results, sse, tomcat, netty, procedure]
created: 2026-12-08
updated: 2026-12-08
---

# SSE 벤치마크 진행 기록 (2026-12-08)

[[Netty SSE 20,000 연결 벤치마크 보고서]]와 [[Tomcat vs Netty SSE 비교 보고서]]를 **어떤 순서와 명령으로** 만들었는지 남긴 기록이다.
각 단계는 "어디서 → 무슨 명령 → 결과 → 확인한 것 → 판단" 순서로 적었다.

- **로컬**: 내 PC(작업 셸). 여기서 SSH로 두 서버에 접속했다
- **SUT**: 3.34.50.114 (private 172.31.11.19). 측정 대상 서버
- **loadgen**: 52.79.154.209 (private 172.31.43.120). 부하 생성 서버
- 본문 시간은 KST다. 원본 CSV의 시간은 UTC라서, KST로 보려면 9시간을 더하면 된다

---

## 0. 접속 확인

**로컬**
```bash
cp sse_melonme.pem ~/k.pem && chmod 600 ~/k.pem
curl -s ifconfig.me                      # → 182.252.40.25 (보안그룹 22번 허용 IP와 같음)
ssh -i ~/k.pem ubuntu@3.34.50.114  'hostname; docker ps; free -m'
ssh -i ~/k.pem ubuntu@52.79.154.209 'hostname; free -m'
```
- 결과: SUT에서 `sse-server`, `builders-backend`, `builders-redis`, `builders-db` 4개가 8시간 넘게 실행 중이었다. loadgen은 접속만 확인했다.
- 판단: 22번 포트로 바로 접속되므로 Termius 없이 SSH로 진행한다.

## 1. 사전 점검

**SUT**
```bash
docker inspect sse-server --format '{{.Config.Image}} {{json .Config.Env}}'
wc -l /tmp/tokens.txt
curl -s localhost:8081/actuator/prometheus | grep -E '^sse|jvm_memory_used_bytes'
docker exec sse-server sh -c 'which jcmd'
sysctl net.core.somaxconn net.ipv4.tcp_max_syn_backlog
docker stats --no-stream
```
**loadgen**
```bash
k6 version; node -v; ulimit -n
sysctl net.ipv4.ip_local_port_range
curl -s -o /dev/null -w '%{http_code}' http://172.31.11.19:8081/actuator/health
```
| 확인한 것 | 결과 | 판단 |
|---|---|---|
| sse-server 힙 | `-Xmx512m`, 이미지 `sse-netty:bench` | 프롬프트 조건과 같다 |
| 토큰 | SUT `/tmp/tokens.txt` 20,000줄 | loadgen으로 옮겨야 한다 |
| jcmd | 없음 (JRE 이미지) | 힙 히스토그램을 뽑으려면 JDK 이미지가 필요하다 |
| SUT `tcp_max_syn_backlog` | 128 | 초당 수백 개씩 연결하면 SYN이 버려질 수 있어서 값을 올려야 한다 |
| SUT 메모리 | 가용 약 500MB (backend 487MB, sse-server 320MB 사용 중) | JVM OOM보다 커널 OOM-killer가 먼저 올 수 있어서 dmesg도 함께 본다 |
| loadgen | k6 v2.2.0, Node 20, `ulimit -n 100000`, 포트 범위 32768–60999 | 포트 범위가 20k에 빠듯해서 넓힌다 |
| loadgen → SUT:8081 | 200 | 네트워크는 문제없다 |

- 프롬프트의 k6 스크립트는 `open()`으로 3.4MB 토큰 파일을 VU마다 따로 올린다. 이대로 20k VU를 돌리면 메모리가 바로 부족해진다. 그래서 `SharedArray`로 바꿔 쓰고, 20k는 Node 도구로도 측정하기로 했다.
- 기존 톰캣 보고서에서 앞뒤가 안 맞는 부분을 발견했다(1차는 기본 힙 1.86GiB로 쟀는데 Xmx768m로 표기, Old Gen 139.8%). 그래서 톰캣도 같은 조건으로 다시 재기로 했다.

## 2. 커널 파라미터 조정 (원래 값은 파일로 저장)

**SUT**
```bash
sysctl net.core.somaxconn net.ipv4.tcp_max_syn_backlog net.core.netdev_max_backlog > /tmp/bench/sysctl-original.txt
sudo sysctl -w net.core.somaxconn=65535 net.ipv4.tcp_max_syn_backlog=65535 net.core.netdev_max_backlog=16384
```
**loadgen**
```bash
sysctl net.ipv4.ip_local_port_range > /tmp/bench/sysctl-original.txt
sudo sysctl -w net.ipv4.ip_local_port_range="1024 65535"
```
- `nf_conntrack_max`는 양쪽 다 1,048,576이라 그대로 뒀다.

## 3. 토큰 전달: 첫 시도 실패

**SUT**에서 `python3 -m http.server 9999`를 띄우고 loadgen에서 받으려 했지만 실패했다.
- 원인: 보안그룹 `sse-sut-sg`가 loadgen에서 오는 8080/8081만 허용하고, 9999는 막혀 있다.
- 판단: 보안그룹은 열지 않고 로컬을 거쳐 옮긴다.

**로컬**
```bash
scp -i ~/k.pem ubuntu@3.34.50.114:/tmp/tokens.txt .
scp -i ~/k.pem tokens.txt ubuntu@52.79.154.209:/tmp/bench/tokens.txt
```
- 결과: loadgen에 20,000줄이 들어갔고, md5가 SUT 원본과 같았다.

## 4. sse-server를 JDK 이미지로 교체

**SUT**
```bash
mkdir ~/sse-jdk && cd ~/sse-jdk
docker cp sse-server:/app/app.jar ./app.jar      # 기존 jar를 그대로 사용
# Dockerfile: FROM eclipse-temurin:17-jdk-jammy / COPY app.jar / ENTRYPOINT java -jar app.jar
docker build -t sse-netty:bench-jdk .
docker stop sse-server && docker rename sse-server sse-server-jre-old   # 원래대로 되돌릴 때 쓰려고 보관
```
- 재기동 스크립트 `/tmp/bench/start-netty.sh`를 만들었다(`raw-2026-12-08/sut/start-netty.sh`). 매번 컨테이너를 지우고 새로 띄운 다음, `/actuator/health`가 응답할 때까지 기다린다.
- JVM 옵션: `-Xms256m -Xmx${XMX:-512m} -XX:+ExitOnOutOfMemoryError -XX:NativeMemoryTracking=summary -Xlog:gc*:file=/tmp/gc.log`
- 확인: `docker exec sse-server jcmd 1 VM.flags` → `MaxHeapSize=536870912`이고 NMT가 켜져 있었다. 이제 jcmd를 쓸 수 있다.
- 리포의 `.local/sse-server/Dockerfile` 실행 이미지도 `17-jre-jammy`에서 `17-jdk-jammy`로 바꿨다.

## 5. 측정 스크립트 준비

| 파일 | 위치 | 하는 일 |
|---|---|---|
| `monitor.sh` | SUT | 5초마다 actuator에서 연결 수·힙·direct buffer·스레드 수를 읽고, `docker stats`의 컨테이너 메모리·CPU와 호스트 `MemAvailable`까지 CSV로 남긴다 |
| `snapshot.sh` | SUT | `jcmd GC.class_histogram`(Full GC 후 live 객체) → `GC.heap_info` → `VM.native_memory summary` → `Thread.print` → `docker stats`, `free`, `ss -s` 순서로 수집한다 |
| `sse-k6.js` | loadgen | ramping-vus, `SharedArray`로 토큰 공유, `discardResponseBodies` 사용 |
| `lg-monitor.sh` | loadgen | k6/node RSS, 가용 메모리, CPU idle, SUT로 맺힌 ESTABLISHED 연결 수 |
| `sse-load.js` | loadgen | 리포의 Node 부하 도구를 그대로 복사 |

스크립트를 처음 돌렸을 때 값이 잘못 나와서 고친 것:
- 힙이 0.0으로 나왔다. `id="G1 Eden Space"`처럼 라벨 안에 공백이 있어서 awk의 `$2`가 값이 아니었다. 마지막 필드인 `$NF`를 읽도록 고쳤다.
- 톰캣 쪽 힙도 0.0으로 나왔다. 톰캣 메트릭은 라벨 순서가 `{application="backend",area="heap",...}`로 달라서 정규식을 `\{.*area="heap"`으로 고쳤다.

## 6. Netty k6 2,000: 첫 실행에서 전부 401

**loadgen**
```bash
k6 run -e N=2000 -e RAMP=30s -e HOLD=60s sse-k6.js
```
- 결과: VU는 2,000까지 올라갔는데 서버의 `sse_active_connections`는 0이었고 CPU는 190%였다. k6 iteration이 초당 수백 번씩 "완료"되고 있었다.
- 확인: `curl -i ".../subscribe?token=<1번 토큰>"` → `401 Unauthorized`. 토큰 payload를 base64로 풀어 보니 `exp`가 2026-12-08 08:21(KST)로 이미 지나 있었다(TTL 6h).
- 판단: 연결이 바로 거절되고 k6가 다시 요청하는 루프였다. 이 실행 결과는 버렸다(`_scratch/netty-k6-2k-401-expired-token.txt`).

**토큰 재발급**: 같은 시크릿, HS256, `sub` 1~20000, `role` THERAPIST, TTL 24h
- `iat=1796693675` (2026-12-08 10:34:35 KST), `exp=1796780075` (2026-12-09 10:34:35 KST). 이후 모든 측정(10:39~11:06)이 이 유효기간 안에서 진행됐다. 원본은 SUT 토큰을 만들 때 넘긴 인자(`python3 gen_tokens.py 1796693675 1796780075 ...`)와 토큰 payload다.
- 로컬에서 Python 표준 라이브러리(hmac)로 만들어 loadgen에 scp로 보냈다.
- SUT로 보내는 scp 업로드는 중간에 멈췄다(다운로드는 정상, 원인은 확인 못 함). 그래서 **SUT에서 같은 iat/exp로 직접 생성**했다(`gen_tokens.py`). 양쪽 md5가 같은 것을 확인했다.
- 확인: loadgen에서 `curl -N -i ".../subscribe?token=<20000번 토큰>"` → `200`, `event:connect / data:connected`.

## 7. Netty k6 2,000 재실행 (Xmx512m)

- 결과: 2,000 연결을 드롭 없이 유지했다. 이때 **k6 RSS는 373MB**였다.
- 판단: VU 하나에 약 0.18MB를 쓰니 20k면 3.7GB가 필요하다. loadgen 가용 메모리 3.3GB로는 부족하다. 그래서 k6는 10k까지만 쓰고, 20k는 Node 도구로 측정한다.

## 8. Netty 0연결 기준값

**SUT**
```bash
/tmp/bench/start-netty.sh && sleep 20 && /tmp/bench/snapshot.sh sse-server netty-0
```
- 처음에는 `heap_info`를 histogram보다 먼저 찍어서, 쓰레기 객체까지 포함된 113MB가 나왔다. 순서를 바꿔 histogram이 Full GC를 먼저 하게 했고, **live heap 19.3MB**를 기준값으로 잡았다.
- 처음에 나온 113MB는 어떤 계산에도 사용하지 않았다. 이후 모든 기준값은 histogram(Full GC 후) 기준의 19.3MB다.

## 9. Netty k6 10,000 (Xmx512m)

**loadgen**
```bash
k6 run -e N=10000 -e RAMP=60s -e HOLD=120s sse-k6.js
```
**SUT** (연결 유지 중): `snapshot.sh sse-server netty-k6-10k`

- 결과: 10,000 연결을 약 2분 동안 드롭 없이 유지했다. loadgen의 k6 RSS는 1,744MB였다.
- 교차검증 (측정 후 `loadgen/lg-netty-k6-10k.csv` 기록으로 확인): 유지 구간(10:44:16~10:45:47) loadgen ESTABLISHED가 계속 10,000이어서 서버 게이지와 같았다.
- histogram Total **307,258,376B** → (307,258,376 − 19,276,440) ÷ 10,000 = **연결당 28,798B**
- 상위 객체: `Object[]`, `ConcurrentHashMap$Node[]`, `SpscArrayQueue`(연결당 4개), `FluxOnErrorResume$ResumeSubscriber`(연결당 11개)
- 판단: 연결당 약 29KB면 **Xmx512m에 20k(약 590MB)는 들어가지 않는다.** 프롬프트의 성공 기준은 못 맞출 가능성이 크다. 그래서 512m로 20k를 걸어 실제로 어디서 깨지는지 확인하고, 톰캣과 같은 768m로도 한 번 더 재기로 했다.

## 10. Netty Node 20,000 (Xmx512m): 실패 지점 확인

**SUT**: `sudo dmesg -C; /tmp/bench/start-netty.sh`
**loadgen**
```bash
TARGET_URL=http://172.31.11.19:8081/subscribe TOKENS_FILE=/tmp/bench/tokens.txt \
CONCURRENCY=20000 RAMP_BATCH=100 RAMP_INTERVAL_MS=600 timeout -s INT 300 node sse-load.js
```
결과(monitor CSV):
```
10:47:51 10,800 연결  heap 417MB
10:48:25 16,486 연결  heap 491MB   ← 마지막 정상 응답
10:48:33~           actuator 응답 없음, CPU 150~185%
```
- 확인 1: 이때 `docker exec sse-server tail /tmp/gc.log`를 보니 `Pause Full (G1 Compaction Pause) 509M->508M(512M) 1297ms`가 계속 반복되고 있었다. GC가 메모리를 거의 회수하지 못하는 상태였다.
- 확인 2: `docker logs sse-server | grep Terminating` → **10:51:10에 `OutOfMemoryError: Java heap space`**
- 확인 3: `docker inspect` 결과는 `OOMKilled=false`, `sudo dmesg | grep -i oom` 결과는 0건이었다. 커널이 프로세스를 죽인 게 아니라 **JVM 힙이 한계**였다.
- 확인 4: 서버 로그의 마지막 값이 `activeConnections=17744`였고, Node 출력도 `connected=17744`였다.
- 확인 5 (측정 후 `loadgen/lg-netty512-node-20k.csv` 기록으로 확인): 10:49:00부터 loadgen ESTABLISHED는 20,000이었지만, 서버 게이지는 최대 17,744에서 멈춰 있었다. TCP 연결은 커널이 받아 줬어도 애플리케이션이 SSE 응답을 시작하지 못한 연결이 있었다는 뜻이다. 그래서 이 실행에서는 ESTABLISHED가 아니라 서버 게이지와 connect 이벤트 수를 기준으로 삼았다. JVM이 종료된 뒤(10:51:27 샘플) ESTABLISHED는 0이 됐다.
- 판단: Xmx512m의 한계는 정상 응답 기준 약 16,500이다. 이론값 (512MiB − 19MB) ÷ 28.8KB ≈ 18,000과도 맞는다.
- 판단: builders-backend가 함께 떠 있어 호스트 가용 메모리가 48MB까지 내려갔지만, 컨테이너는 커널 OOM-killer가 아닌 JVM 힙 OOM으로 종료됐으므로(OOMKilled=false, dmesg 0건) 호스트 메모리 경합은 한계 원인이 아니다.

**문제 발견**: 이 실행의 GC 로그가 남지 않았다.
- 원인: `-Xlog` 옵션을 `JAVA_TOOL_OPTIONS`에 넣었더니, 측정 중에 실행한 `jcmd`도 이 옵션을 물려받아 같은 `/tmp/gc.log`를 덮어썼다.
- 조치: 옵션을 `JDK_JAVA_OPTIONS`(java 실행기만 읽는 변수)로 옮기고 `JAVA_TOOL_OPTIONS`는 비웠다. 이후 실행에서는 jcmd를 돌려도 gc.log가 유지되는 것을 확인했다.

## 11. Netty Node 20,000 (Xmx768m): 톰캣과 같은 힙

**SUT**
```bash
XMX=768m /tmp/bench/start-netty.sh
/tmp/bench/snapshot.sh sse-server netty768-0     # 기준 live heap 19.3MB
docker stop builders-backend                      # 톰캣 측정 때 sse-server를 끄는 것과 조건을 맞춤
sudo dmesg -C
```
**loadgen**: 10번과 같은 명령 (`timeout 330`)

- 10:55:02에 20,000에 도달했다. 10:58:12까지 **3분 10초 동안, 5초 간격 샘플 32개가 모두 20,000**이었다.
- 교차검증: 같은 구간에 loadgen ESTABLISHED(`loadgen/lg-netty768-node-20k.csv`)도 계속 20,000이었고, Node 출력도 `connected=20000 failed=0`이었다. 서버 게이지, 커널 소켓 수, 클라이언트 connect 이벤트 세 가지가 모두 일치했다.
- 유지 중 **SUT**에서 `snapshot.sh sse-server netty768-node-20k`
  - histogram Total **593,099,672B** → 힙 상한(805,306,368B)의 **73.6%**
  - 연결당 (593,099,672 − 19,292,280) ÷ 20,000 = **28,690B**. 10k 때(28,798B)와 거의 같아서, 메모리가 연결 수에 정비례한다는 걸 알 수 있다
  - 스레드 34개, 컨테이너 1.08GiB, 호스트 가용 메모리 최저 214MB
- 알림 전달 확인 (연결 유지 중)
  - **SUT**: `for u in 1 5000 10000 15000 20000; do docker exec builders-redis redis-cli publish sse:notifications:$u '{"bench":'$u'}'; done` → 각각 구독자 1명(`1`)
  - **loadgen**: Node 출력 `events_recv=5`. 20k 상태에서도 알림이 정상 전달된다
- GC 로그 확인: `grep -c "Pause Full"` 결과는 4건이었다. 시작 로그를 빼면 모두 `Heap Inspection Initiated GC`, 즉 jcmd가 일으킨 것이었다. **부하 때문에 생긴 Full GC는 0회**다. Young GC 최대 정지 시간은 120ms였다.
- 판단: 같은 768m 힙이면 Netty는 20,000 연결을 안정적으로 유지한다. 이론상 한계는 (768MiB − 19MB) ÷ 28.7KB ≈ 27,400이다.

## 12. Tomcat 재측정 준비

**SUT**
```bash
docker stop sse-server
docker exec builders-db psql -U builders -d builders -tAc "select count(*), max(id) from users"   # → 10001, 10001
```
- 판단: 유저가 1~10,001까지 있다. 톰캣은 6천 근처에서 OOM이 날 것으로 예상되니, 시드를 추가하지 않고 기존 유저로 충분하다.
- 백엔드 코드 확인: `JwtAuthenticationFilter`가 `/api/v1/notifications/subscribe`에서 `?token=`을 받고, `JwtTokenProvider`가 같은 시크릿에 `sub`=userId를 쓴다. 그래서 같은 토큰을 그대로 쓸 수 있다.

관측 옵션만 추가하는 compose 오버라이드 (`raw-2026-12-08/sut/compose-bench.yml`):
```yaml
services:
  backend:
    environment:
      JDK_JAVA_OPTIONS: "-XX:NativeMemoryTracking=summary -Xlog:gc*:file=/tmp/gc.log:time,uptime"
    ulimits:
      nofile: { soft: 100000, hard: 100000 }
```
```bash
docker compose -f docker-compose.yml -f docker-compose.override.yml -f /tmp/bench/compose-bench.yml \
  --profile full up -d --no-build backend
docker exec builders-backend jcmd 1 VM.flags     # MaxHeapSize=805306368 (Xmx768m 그대로), NMT 켜짐
```
- 확인: loadgen에서 `curl -i ".../api/v1/notifications/subscribe?token=<500번 토큰>"` → `200`
- 톰캣의 연결 수 메트릭 이름은 `sse_active_users`였다.
- 기준값: `snapshot.sh builders-backend tomcat-0` → live heap **53,671,824B**. 풀 앱이라 Netty보다 기본 힙이 크다.

## 13. Tomcat 한계 측정

**loadgen** (Netty와 같은 도구, 같은 램프업 속도)
```bash
TARGET_URL=http://172.31.11.19:8080/api/v1/notifications/subscribe TOKENS_FILE=/tmp/bench/tokens.txt \
CONCURRENCY=10000 RAMP_BATCH=100 RAMP_INTERVAL_MS=600 timeout -s INT 300 node sse-load.js
```
결과:
```
11:01:33    703 연결  heap 178MB  스레드 221
11:01:50  3,519 연결  heap 552MB
11:01:59  5,189 연결  heap 714MB  컨테이너 1.12GiB
11:02:07  Node connected=6026
11:02:12  Node connected=6041 (이후 더 늘지 않음)
11:02:17  connected=6041 그대로, attempted만 늘고 failed=8030
```
- 시각은 `loadgen/out-tomcat-node-10k.txt`의 5초 간격 출력(UTC 02:02:07.676Z, 02:02:12.676Z, 02:02:17.677Z)을 KST로 바꾼 값이다. 5초 간격이라 6,041에 도달한 정확한 순간은 **11:02:07~11:02:12 사이**까지만 알 수 있다. JVM이 종료된 시각은 컨테이너 재시작 시각(11:02:17.6, `docker inspect StartedAt`)보다 앞이라는 것만 확인했다. OOM 로그 줄 자체의 시각은 원본 미확인이다.
- 교차검증 (측정 후 `loadgen/lg-tomcat-node-10k.csv` 기록으로 확인): 11:02:10 샘플의 loadgen ESTABLISHED는 7,121로, 앱 connected 6,041보다 많았다. Netty 512m 실행과 마찬가지로 커널이 받은 TCP 연결과 실제 SSE 연결이 달랐다. 그래서 한계값은 Node connected 기준으로 잡았다.
- 확인: `docker logs builders-backend | grep Terminating` → `OutOfMemoryError: Java heap space`. `docker inspect` 결과 `RestartCount=1`이었다(restart 정책으로 자동 재시작됨).
- 판단: **Xmx768m 톰캣 한계는 6,041**이다. 기존 보고서의 "약 6,100"과 같은 수준이다. 기존 1차 테스트가 실제로 어떤 힙 설정이었든, 768m 기준 결론은 맞다.
- 아쉬운 점: 자동 재시작되면서 새 JVM이 gc.log를 처음부터 다시 써서, OOM 직전의 GC 로그는 남지 않았다.

## 14. Tomcat 5,000 연결 유지 + 힙 분석

**SUT**: `docker restart builders-backend`
**loadgen**: 13번 명령에서 `CONCURRENCY=5000`, `timeout 200`으로 바꿔 실행
**SUT** (연결 유지 중): `snapshot.sh builders-backend tomcat-node-5k`

- 결과: 5,000 연결을 약 2분 유지했다(샘플 21개).
- 교차검증 (측정 후 `loadgen/lg-tomcat-node-5k.csv` 기록으로 확인): 유지 구간 loadgen ESTABLISHED가 계속 5,000으로 서버 게이지와 같았다.
- histogram Total **640,845,392B** → (640,845,392 − 53,671,824) ÷ 5,000 = **연결당 117,435B**
- 상위 객체: `byte[]` 310,008,144B(연결당 약 62KB), `char[]` 165,050,392B(연결당 약 33KB), `ByteChunk`, `CharChunk`, `MessageBytes`
- 확인: `byte[]`와 `char[]`만 더하면 연결당 95,012B다. 기존 보고서의 "96KB"는 이 두 배열만 센 값이었다.
- 스레드: 234개(워커 200개가 모두 생성됨). Netty는 20k에서 34개였다.
- 판단: 연결당 힙이 117KB와 28.7KB로 **약 4.1배 차이**가 난다. 톰캣 이론 한계는 (768MiB − 53.7MB) ÷ 117KB ≈ 6,400이고, 실측은 6,041이었다.

## 15. 원복과 데이터 회수

**SUT**
```bash
cd ~/therapist_community_BE
docker compose -f docker-compose.yml -f docker-compose.override.yml --profile full up -d --no-build backend   # 오버라이드 제거
docker rm -f sse-server && docker rename sse-server-jre-old sse-server && docker start sse-server           # 원래 JRE 컨테이너로 복구
sudo sysctl -w net.core.somaxconn=4096 net.ipv4.tcp_max_syn_backlog=128 net.core.netdev_max_backlog=1000
tar czf /tmp/sut-bench.tgz --exclude=tokens.txt -C /tmp bench
```
**loadgen**
```bash
sudo sysctl -w net.ipv4.ip_local_port_range="32768 60999"
tar czf /tmp/lg-bench.tgz --exclude=tokens.txt -C /tmp bench
```
**로컬**: 두 tgz 파일을 scp로 받아 `raw-2026-12-08/sut`, `raw-2026-12-08/loadgen`에 풀었다.

- 원복 확인: `docker ps` 결과 `sse-server(sse-netty:bench)`, `builders-backend`, `builders-redis`, `builders-db` 모두 Up이었다.
- SUT에는 `sse-netty:bench-jdk` 이미지와 `~/sse-jdk/`, `/tmp/bench/`가 남아 있다.

## 16. 수치 검증

보고서에 쓴 숫자는 모두 원본 파일에서 다시 계산했다.

| 보고서 수치 | 원본 | 계산 |
|---|---|---|
| Netty 연결당 28,798B | `snap-netty-0`, `snap-netty-k6-10k`의 histogram Total | (307,258,376 − 19,276,440) ÷ 10,000 |
| Netty 연결당 28,690B | `snap-netty768-0`, `snap-netty768-node-20k` | (593,099,672 − 19,292,280) ÷ 20,000 |
| Netty 힙 73.6% | 같은 파일 | 593,099,672 ÷ 805,306,368 |
| 20,000 유지 3분 10초, 드롭 0 | `mon-netty768-node-20k.csv` | conns=20000인 샘플 32개, 10:55:02~10:58:12 |
| Netty 512m 마지막 정상 응답 16,486 | `mon-netty512-node-20k.csv` | 10:48:25 행 |
| Tomcat 한계 6,041 | `loadgen/out-tomcat-node-10k.txt` | connected 값이 멈춘 지점 |
| Tomcat 연결당 117,435B | `snap-tomcat-0`, `snap-tomcat-node-5k` | (640,845,392 − 53,671,824) ÷ 5,000 |
| 4.1배 / 3.3배 | | 117,435 ÷ 28,690 / 20,000 ÷ 6,041 |
| k6 10k RSS 1,744MB | `loadgen/lg-netty-k6-10k.csv` | k6_rss_mb 최댓값 |

## 진행 중 겪은 문제 정리

| 문제 | 원인 | 조치 |
|---|---|---|
| 토큰 전달용 9999 포트 연결 실패 | 보안그룹이 8080/8081만 허용 | 로컬을 거쳐 scp로 전달 |
| k6 첫 실행이 전부 401 | 토큰 TTL 6h 만료 | 24h 토큰 재발급 |
| SUT로 scp 업로드가 멈춤 | 원인 미확인 (다운로드는 정상) | SUT에서 같은 iat/exp로 토큰을 직접 만들고 md5로 동일한지 확인 |
| 모니터의 힙 값이 0.0 | 라벨 안 공백, 라벨 순서 차이 | awk를 `$NF`로, 정규식 수정 |
| Netty 512m 실행의 GC 로그 유실 | jcmd가 `JAVA_TOOL_OPTIONS`의 `-Xlog`를 물려받아 덮어씀 | 옵션을 `JDK_JAVA_OPTIONS`로 옮김 |
| Tomcat OOM 직전 GC 로그 유실 | 자동 재시작 후 새 JVM이 같은 파일에 기록 | 5,000 연결 유지 스냅샷으로 힙 근거를 대신함 |
| k6로 20k 측정 불가 | VU당 약 0.17MB → 3.5GB 필요 | 20k는 Node 도구로 측정 |
