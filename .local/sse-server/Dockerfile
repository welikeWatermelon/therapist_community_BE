# ============================================================
# sse-server (네티 WebFlux) 벤치마크용 Dockerfile
# 빌드: cd therapist_community_BE && docker build -t sse-netty:bench -f .local/sse-server/Dockerfile .local/sse-server/
# ============================================================

# Stage 1: Build
FROM eclipse-temurin:17-jdk-jammy AS builder
WORKDIR /app
COPY build.gradle ./
COPY src/ src/

# Gradle wrapper 없이 직접 설치
RUN apt-get update && apt-get install -y --no-install-recommends wget unzip && \
    wget -q https://services.gradle.org/distributions/gradle-8.14.4-bin.zip -O /tmp/gradle.zip && \
    unzip -q /tmp/gradle.zip -d /opt && \
    rm /tmp/gradle.zip && \
    /opt/gradle-8.14.4/bin/gradle bootJar --no-daemon -x test

# Stage 2: Run
FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=builder /app/build/libs/*.jar app.jar

ENV TZ=Asia/Seoul
ENV JAVA_TOOL_OPTIONS="-Xms256m -Xmx512m -XX:+ExitOnOutOfMemoryError -Duser.timezone=Asia/Seoul"

EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
