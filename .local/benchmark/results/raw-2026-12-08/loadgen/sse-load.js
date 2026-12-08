#!/usr/bin/env node
'use strict';

const http = require('http');
const fs = require('fs');
const path = require('path');
const url = require('url');

// ── 환경변수 ──
const TARGET_URL    = process.env.TARGET_URL    || 'http://localhost:8081/subscribe';
const CONCURRENCY   = parseInt(process.env.CONCURRENCY   || '50', 10);
const RAMP_BATCH    = parseInt(process.env.RAMP_BATCH    || '50', 10);
const RAMP_INTERVAL = parseInt(process.env.RAMP_INTERVAL_MS || '100', 10);
const TOKENS_FILE   = process.env.TOKENS_FILE   || path.join(__dirname, '..', 'tokens.txt');
const TOKEN_MODE    = process.env.TOKEN_MODE    || 'query'; // "query" | "header"

// ── 토큰 로드 ──
const tokens = fs.readFileSync(TOKENS_FILE, 'utf8')
    .split('\n')
    .map(l => l.trim())
    .filter(Boolean);

if (tokens.length === 0) {
    console.error('ERROR: tokens.txt is empty or not found at', TOKENS_FILE);
    process.exit(1);
}

if (tokens.length < CONCURRENCY) {
    console.error(`WARN: tokens (${tokens.length}) < CONCURRENCY (${CONCURRENCY}). Some tokens will be reused.`);
}

// ── 통계 ──
let attempted   = 0;
let connected   = 0;   // connect 이벤트 수신 완료
let failed      = 0;
let eventsRecv  = 0;   // notification 이벤트 수신 수
const activeReqs = new Set();

// ── SSE 파서 (빌트인 http 기반) ──
function openConnection(index) {
    const token = tokens[index % tokens.length];
    const parsed = url.parse(TARGET_URL);

    let reqPath = parsed.path;
    const headers = {};

    if (TOKEN_MODE === 'query') {
        const sep = reqPath.includes('?') ? '&' : '?';
        reqPath += sep + 'token=' + token;
    } else {
        headers['Authorization'] = 'Bearer ' + token;
    }
    headers['Accept'] = 'text/event-stream';
    headers['Cache-Control'] = 'no-cache';

    const options = {
        hostname: parsed.hostname,
        port: parsed.port || 80,
        path: reqPath,
        method: 'GET',
        headers: headers,
    };

    attempted++;

    const req = http.request(options, (res) => {
        if (res.statusCode !== 200) {
            failed++;
            res.resume(); // drain
            return;
        }

        let buffer = '';
        let currentEvent = '';

        res.setEncoding('utf8');
        res.on('data', (chunk) => {
            buffer += chunk;
            const lines = buffer.split('\n');
            buffer = lines.pop(); // 마지막 미완성 라인 보존

            for (const line of lines) {
                if (line.startsWith('event:')) {
                    currentEvent = line.slice(6).trim();
                } else if (line.startsWith('data:')) {
                    if (currentEvent === 'connect') {
                        connected++;
                    } else if (currentEvent === 'notification') {
                        eventsRecv++;
                    }
                    currentEvent = '';
                }
            }
        });

        res.on('error', () => { failed++; });
    });

    req.on('error', () => { failed++; });

    req.end();
    activeReqs.add(req);
    return req;
}

// ── Ramp-up ──
let opened = 0;
const rampTimer = setInterval(() => {
    const batch = Math.min(RAMP_BATCH, CONCURRENCY - opened);
    for (let i = 0; i < batch; i++) {
        openConnection(opened);
        opened++;
    }
    if (opened >= CONCURRENCY) {
        clearInterval(rampTimer);
    }
}, RAMP_INTERVAL);

// ── 5초마다 통계 ──
const statsTimer = setInterval(() => {
    console.log(
        `[${new Date().toISOString()}]  ` +
        `attempted=${attempted}  connected=${connected}  failed=${failed}  ` +
        `events_recv=${eventsRecv}`
    );
}, 5000);

// ── Ctrl+C graceful shutdown ──
process.on('SIGINT', () => {
    console.log('\nShutting down...');
    clearInterval(rampTimer);
    clearInterval(statsTimer);
    for (const req of activeReqs) {
        try { req.destroy(); } catch (_) {}
    }
    console.log(
        `Final:  attempted=${attempted}  connected=${connected}  ` +
        `failed=${failed}  events_recv=${eventsRecv}`
    );
    process.exit(0);
});

console.log(`SSE Load Generator started`);
console.log(`  target=${TARGET_URL}  concurrency=${CONCURRENCY}  ramp=${RAMP_BATCH}/${RAMP_INTERVAL}ms`);
console.log(`  token_mode=${TOKEN_MODE}  tokens_file=${TOKENS_FILE}`);
console.log(`  tokens_loaded=${tokens.length}`);
console.log('');
