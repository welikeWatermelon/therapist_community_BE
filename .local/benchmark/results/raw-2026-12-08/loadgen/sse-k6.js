// SSE 연결 유지 부하 (k6). 연결 성공 여부의 기준은 서버 메트릭(sse_active_connections).
// k6는 SSE 응답이 끝나야 status를 알 수 있어서, 유지 중인 연결은 k6 쪽에선 "진행 중 요청"으로 남는다.
import http from "k6/http";
import { SharedArray } from "k6/data";
const tokens = new SharedArray("tokens", () => open("/tmp/bench/tokens.txt").trim().split("\n"));
const N = parseInt(__ENV.N || "2000");
const TARGET = __ENV.TARGET || "http://172.31.11.19:8081/subscribe";
export const options = {
  discardResponseBodies: true,
  scenarios: { sse: { executor: "ramping-vus", startVUs: 0,
    stages: [ { duration: __ENV.RAMP || "1m", target: N }, { duration: __ENV.HOLD || "1m", target: N } ],
    gracefulRampDown: "0s", gracefulStop: "0s" } },
};
export default function () {
  const t = tokens[(__VU - 1) % tokens.length];
  http.get(`${TARGET}?token=${t}`, { timeout: "900s", headers: { Accept: "text/event-stream" }, tags: { name: "SSE" } });
}
