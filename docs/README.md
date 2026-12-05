# Docs Index

`docs/`는 아래 기준 문서만 업데이트합니다. 같은 주제를 여러 파일에 다시 적지 않습니다.

## 아키텍처/ — 코드 구조 & 설계

- [ARCHITECTURE.md](./아키텍처/2026-07-17_ARCHITECTURE.md): 레이어 구조, 요청 흐름, 주요 컴포넌트, 도메인 목록
- [FILE_STRUCTURE.md](./아키텍처/2026-07-17_FILE_STRUCTURE.md): 전체 패키지 트리, 폴더 역할, 네이밍 패턴
- [DECISIONS.md](./아키텍처/2026-07-17_DECISIONS.md): 도메인별 설계 결정 이유
- [CONVENTIONS.md](./아키텍처/2026-07-17_CONVENTIONS.md): 패키지 규칙, 소프트 삭제, 응답/예외 형식, 트랜잭션 규칙
- [NOTIFICATION.md](./아키텍처/2026-07-17_NOTIFICATION.md): SSE 알림 아키텍처 (AFTER_COMMIT + @Async 파이프라인)
- [ANALYTICS.md](./아키텍처/2026-07-17_ANALYTICS.md): 사용자 이벤트 수집 레이어 (user_events, Phase 1)
- [FOLLOW.md](./아키텍처/2026-07-17_FOLLOW.md): 팔로우/팔로잉 기능 설계
- [VISIBILITY_POLICY.md](./아키텍처/2026-07-17_VISIBILITY_POLICY.md): 게시글 공개 범위 정책
- [notification-system.md](./아키텍처/2026-07-17_notification-system.md): 알림 시스템 전체 흐름
- [message-system.md](./아키텍처/2026-07-17_message-system.md): 쪽지 시스템

## API명세/ — API 관련

- [API_RULES.md](./API명세/2026-07-17_API_RULES.md): URL 패턴, 인증, 응답/에러 형식, 페이지네이션 규칙
- [API_SPEC.md](./API명세/2026-07-17_API_SPEC.md): 수기 API 설명서 (실제 최신 계약은 Swagger/OpenAPI 우선)
- [openapi.json](./API명세/openapi.json): springdoc 자동 생성 OpenAPI 3.1 스펙
- [SSE_NOTIFICATION_GUIDE.md](./API명세/2026-07-17_SSE_NOTIFICATION_GUIDE.md): SSE 실시간 알림 프론트 통합 가이드
- [FEED_API_GUIDE.md](./API명세/2026-07-17_FEED_API_GUIDE.md): 피드 API 가이드

## 운영/ — 운영 & 인프라

- [CLOUD_HANDOFF_PACKAGE.md](./운영/2026-07-17_CLOUD_HANDOFF_PACKAGE.md): 클라우드 배포, systemd, Nginx, 환경변수, CloudWatch
- [SERVER_CHECK_RUNBOOK.md](./운영/2026-03-25_SERVER_CHECK_RUNBOOK.md): 운영 서버 점검과 장애 구분 절차
- [BRANCH_OPERATIONS_GUIDE.md](./운영/2026-07-17_BRANCH_OPERATIONS_GUIDE.md): 브랜치 운영 규칙
- [ops-todo.md](./운영/2026-07-17_ops-todo.md): 미완료 운영 작업 체크리스트

## 인수인계/ — 프론트엔드 인수인계

- [FRONTEND_HANDOFF.md](./인수인계/2026-07-17_FRONTEND_HANDOFF.md): 프론트 전달 기준 문서 (템플릿 포함)
- [REACTIONS_RENAME.md](./인수인계/2026-04-21_REACTIONS_RENAME.md): 반응 타입 리네이밍
- [PRIVATE_UX.md](./인수인계/2026-04-29_PRIVATE_UX.md): 비공개 UX 변경
- [CORS_MOBILE_ORIGINS.md](./인수인계/2026-06-15_CORS_MOBILE_ORIGINS.md): 모바일 CORS 설정

## 기획/ — 기획 & 정책

- [policy_decisions.md](./기획/2026-03-27_therapist_community_policy_decisions.md): 정책 결정 배경
- [feature_spec.csv](./기획/2026-07-17_therapist_community_feature_spec.csv): 기능명세 CSV
- [requirements_spec.csv](./기획/2026-07-17_therapist_community_requirements_spec.csv): 요구사항명세 CSV

## 성능/ — 성능 측정 & 튜닝

- [connection-pool-and-thread-tuning.md](./성능/2026-07-17_connection-pool-and-thread-tuning.md): 커넥션 풀 & 스레드 튜닝
- [observability.md](./성능/2026-07-17_observability.md): 관측성 설정
- [HANDS_ON.md](./성능/2026-04-22_HANDS_ON.md): 성능 측정 실습
- [k6/](./성능/k6/): k6 부하 테스트 스크립트
- [results/](./성능/results/): 성능 측정 결과 (JSON + 요약)

## 검색/ — 검색 최적화 리포트

- 2026-04-21 검색 Level 0 감사 및 7건 최적화 커밋 리포트

## 학습/ — 학습 기록 & 블로그

- [SSE_JWT_FIX_ANALYSIS.md](./학습/2026-07-17_SSE_JWT_FIX_ANALYSIS.md): SSE JWT 토큰 만료 버그 분석
- [RELEVANCE_SEARCH.md](./학습/2026-07-17_RELEVANCE_SEARCH_INITIAL_IMPLEMENTATION.md): 유사도 검색 초기 구현
- [cache-stampede-vs-avalanche.md](./학습/2026-07-17_cache-stampede-vs-avalanche.md): 캐시 스탬피드 vs 눈사태
- [sse-multi-server-nginx.md](./학습/2026-07-17_sse-multi-server-nginx.md): SSE 멀티서버 Nginx 설정

## 포트폴리오/ — 포트폴리오 소재

- [POST_NOTIFICATION_PORTFOLIO.md](./포트폴리오/2026-07-17_POST_NOTIFICATION_PORTFOLIO.md): 알림 시스템 포트폴리오
- [SEARCH_BENCHMARK_GUIDE.md](./포트폴리오/2026-07-17_SEARCH_BENCHMARK_GUIDE.md): 검색 벤치마크 가이드

## 편집 원칙

- 한 주제에는 기준 문서 하나만 둡니다.
- 전달용 템플릿은 실제 값 대신 플레이스홀더를 사용합니다.
- 시크릿, 실계정 비밀번호, 개인 키 경로는 저장소 문서에 적지 않습니다.
