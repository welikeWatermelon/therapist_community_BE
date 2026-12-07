package com.therapyCommunity_Vol1.sseserver;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.util.Date;

/**
 * 벤치마크용 토큰 대량 발급기.
 * 환경변수:
 *   TOKEN_COUNT  — 발급할 토큰 수 (기본 3000)
 *   TOKEN_ROLE   — role claim 값 (기본 THERAPIST)
 *   JWT_SECRET   — 서명 시크릿 (기본값 = sse-server application.yml 기본값과 동일)
 *
 * 출력: benchmark/tokens.txt (한 줄에 토큰 하나, userId 1..N)
 */
public class BenchmarkTokenGenerator {

    private static final long TTL_MILLIS = 6 * 60 * 60 * 1000L; // 6시간

    public static void main(String[] args) throws IOException {
        String secret = requireEnv("JWT_SECRET");
        int count = Integer.parseInt(env("TOKEN_COUNT", "3000"));
        String role = env("TOKEN_ROLE", "THERAPIST");

        Key key = Keys.hmacShaKeyFor(secret.getBytes());
        Date now = new Date();
        Date expiry = new Date(now.getTime() + TTL_MILLIS);

        // 프로젝트 루트 기준 benchmark/tokens.txt
        Path outDir = Path.of("benchmark");
        if (!Files.exists(outDir)) {
            // sse-server 서브디렉토리에서 실행될 경우
            outDir = Path.of("../benchmark");
        }
        Path outFile = outDir.resolve("tokens.txt");

        try (BufferedWriter writer = Files.newBufferedWriter(outFile)) {
            for (int userId = 1; userId <= count; userId++) {
                String token = Jwts.builder()
                        .setSubject(String.valueOf(userId))
                        .claim("role", role)
                        .setIssuedAt(now)
                        .setExpiration(expiry)
                        .signWith(key, SignatureAlgorithm.HS256)
                        .compact();
                writer.write(token);
                writer.newLine();
            }
        }

        System.out.printf("Generated %d tokens → %s%n", count, outFile.toAbsolutePath());
    }

    private static String requireEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("환경변수 " + name + " 이 설정되지 않았습니다.");
        }
        return value;
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return (value != null && !value.isBlank()) ? value : defaultValue;
    }
}
