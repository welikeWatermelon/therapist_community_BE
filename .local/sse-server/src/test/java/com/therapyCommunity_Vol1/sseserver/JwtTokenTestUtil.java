package com.therapyCommunity_Vol1.sseserver;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

import java.security.Key;
import java.util.Date;

/**
 * [검증용 throwaway] — 동일 시크릿으로 유효 토큰을 발급하는 유틸.
 * 테스트 후 삭제 가능.
 */
public class JwtTokenTestUtil {

    private static final String SECRET = requireEnv("JWT_SECRET");
    private static final Key KEY = Keys.hmacShaKeyFor(SECRET.getBytes());

    private static String requireEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("환경변수 " + name + " 이 설정되지 않았습니다.");
        }
        return value;
    }

    public static String createToken(Long userId, String role, long ttlMillis) {
        Date now = new Date();
        return Jwts.builder()
                .setSubject(String.valueOf(userId))
                .claim("role", role)
                .setIssuedAt(now)
                .setExpiration(new Date(now.getTime() + ttlMillis))
                .signWith(KEY, SignatureAlgorithm.HS256)
                .compact();
    }

    public static void main(String[] args) {
        // userId=42, role=THERAPIST, 1시간 유효
        String token42 = createToken(42L, "THERAPIST", 3600_000L);
        System.out.println("=== TOKEN userId=42 ===");
        System.out.println(token42);

        // userId=99, role=USER, 1시간 유효
        String token99 = createToken(99L, "USER", 3600_000L);
        System.out.println("=== TOKEN userId=99 ===");
        System.out.println(token99);

        // 만료된 토큰
        String expired = createToken(42L, "THERAPIST", -1000L);
        System.out.println("=== EXPIRED TOKEN ===");
        System.out.println(expired);
    }
}
