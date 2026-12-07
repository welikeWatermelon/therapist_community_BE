# ============================================================
# sse-server (네티 WebFlux) 벤치마크용 Dockerfile
# 빌드: docker build -t sse-netty:bench -f sse-server/Dockerfile .
# (빌드 컨텍스트는 프로젝트 루트에서 실행)
# ============================================================

# Stage 1: Build
FROM eclipse-temurin:17-jdk-jammy AS builder
WORKDIR /app
COPY gradle/ gradle/
COPY gradlew settings.gradle ./
COPY sse-server/ sse-server/
RUN ./gradlew :sse-server:bootJar --no-daemon -x test

# Stage 2: Run
FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=builder /app/sse-server/build/libs/*.jar app.jar

ENV TZ=Asia/Seoul
ENV JAVA_TOOL_OPTIONS="-Xms256m -Xmx512m -XX:+ExitOnOutOfMemoryError -Duser.timezone=Asia/Seoul"

EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
