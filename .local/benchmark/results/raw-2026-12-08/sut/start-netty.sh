#!/bin/bash
# sse-server(JDK 이미지)를 깨끗하게 재기동
docker rm -f sse-server >/dev/null 2>&1
docker run -d -e JAVA_TOOL_OPTIONS= --name sse-server --network therapist_community_be_default -p 8081:8081 \
  --ulimit nofile=100000:100000 \
  -e REDIS_HOST=builders-redis -e "JWT_SECRET=local-dev-access-secret-min-32-chars!!" \
  -e "JDK_JAVA_OPTIONS=-Xms256m -Xmx${XMX:-512m} -XX:+ExitOnOutOfMemoryError -XX:NativeMemoryTracking=summary -Xlog:gc*:file=/tmp/gc.log:time,uptime -Duser.timezone=Asia/Seoul" \
  sse-netty:bench-jdk
for i in $(seq 1 60); do curl -sf localhost:8081/actuator/health >/dev/null && { echo "netty up after ${i}s"; exit 0; }; sleep 1; done; echo "netty FAILED to start"; exit 1
