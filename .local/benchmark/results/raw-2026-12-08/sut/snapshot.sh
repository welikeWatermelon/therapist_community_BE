#!/bin/bash
# 사용법: snapshot.sh <container> <label> — 힙/네이티브/스레드 증거 수집
# class_histogram이 Full GC를 먼저 수행하므로, 직후 heap_info는 live 객체 기준 사용량
C=$1; L=$2; D=/tmp/bench/snap-$L; mkdir -p $D
curl -s localhost:8080/actuator/prometheus > /dev/null 2>&1
docker exec $C jcmd 1 GC.class_histogram > $D/class_histogram.txt 2>&1
docker exec $C jcmd 1 GC.heap_info > $D/heap_info.txt 2>&1
docker exec $C jcmd 1 VM.native_memory summary > $D/nmt.txt 2>&1
docker exec $C jcmd 1 Thread.print > $D/threads.txt 2>&1
docker stats --no-stream > $D/docker_stats.txt
free -m > $D/free.txt; ss -s > $D/ss.txt; date > $D/time.txt
echo "snapshot -> $D"; sed -n 3p $D/heap_info.txt; echo "threads=$(grep -c "^\"" $D/threads.txt)"; grep -E "^Total" $D/nmt.txt
