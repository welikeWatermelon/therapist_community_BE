package com.therapyCommunity_Vol1.sseserver;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.Key;

/**
 * 본체 JwtTokenProvider 의 validateToken / getUserId 를 미러링.
 * 서명: HS256, userId 는 subject, 키 생성: Keys.hmacShaKeyFor(secret.getBytes()).
 */
@Component
public class JwtValidator {

    private final Key accessKey;

    public JwtValidator(@Value("${jwt.access-secret}") String accessSecret) {
        this.accessKey = Keys.hmacShaKeyFor(accessSecret.getBytes());
    }

    public boolean validateToken(String token) {
        try {
            Jwts.parserBuilder()
                    .setSigningKey(accessKey)
                    .build()
                    .parseClaimsJws(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    public Long getUserId(String token) {
        return Long.parseLong(
                Jwts.parserBuilder()
                        .setSigningKey(accessKey)
                        .build()
                        .parseClaimsJws(token)
                        .getBody()
                        .getSubject()
        );
    }
}
