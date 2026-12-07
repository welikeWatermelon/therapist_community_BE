package com.therapyCommunity_Vol1.sseserver;

import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(1)
public class JwtAuthWebFilter implements WebFilter {

    private final JwtValidator jwtValidator;

    public JwtAuthWebFilter(JwtValidator jwtValidator) {
        this.jwtValidator = jwtValidator;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();

        // /health, /actuator/** 는 인증 제외
        if ("/health".equals(path) || path.startsWith("/actuator")) {
            return chain.filter(exchange);
        }

        String token = extractToken(exchange);

        if (token == null || !jwtValidator.validateToken(token)) {
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }

        Long userId = jwtValidator.getUserId(token);
        exchange.getAttributes().put("userId", userId);
        return chain.filter(exchange);
    }

    private String extractToken(ServerWebExchange exchange) {
        // 1. Authorization: Bearer 헤더 우선
        String authorization = exchange.getRequest().getHeaders().getFirst("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            return authorization.substring(7);
        }

        // 2. ?token= 쿼리파라미터 폴백 (본체 JwtAuthenticationFilter 와 동일한 우회로)
        String tokenParam = exchange.getRequest().getQueryParams().getFirst("token");
        if (tokenParam != null && !tokenParam.isBlank()) {
            return tokenParam;
        }

        return null;
    }
}
