#!/bin/bash
# 사용법: monitor.sh <container> <port> <metric-name> <outfile>
# 5초마다: 연결 수, 힙, direct buffer, 스레드, 컨테이너 RSS/CPU, 호스트 가용 메모리
C=$1; P=$2; M=$3; OUT=$4
echo "time,conns,heap_used_mb,heap_committed_mb,direct_mb,threads,ctr_mem,ctr_cpu,host_avail_mb" > $OUT
while true; do
  T=$(date +%H:%M:%S)
  PROM=$(curl -s -m 4 localhost:$P/actuator/prometheus)
  CONN=$(echo "$PROM" | awk -v m="$M" "index(\$1,m)==1{print \$NF}")
  HU=$(echo "$PROM" | awk "/^jvm_memory_used_bytes\\{.*area=\"heap\"/{s+=\$NF}END{printf \"%.1f\", s/1048576}")
  HC=$(echo "$PROM" | awk "/^jvm_memory_committed_bytes\\{.*area=\"heap\"/{s+=\$NF}END{printf \"%.1f\", s/1048576}")
  DB=$(echo "$PROM" | awk "/^jvm_buffer_memory_used_bytes\\{.*id=\"direct\"/{printf \"%.1f\", \$NF/1048576}")
  TH=$(echo "$PROM" | awk "/^jvm_threads_live_threads/{print \$NF}")
  DS=$(docker stats --no-stream --format "{{.MemUsage}},{{.CPUPerc}}" $C 2>/dev/null | sed "s# / [^,]*##")
  AV=$(awk "/MemAvailable/{printf \"%d\", \$2/1024}" /proc/meminfo)
  echo "$T,${CONN:-NA},${HU:-NA},${HC:-NA},${DB:-NA},${TH:-NA},${DS:-NA,NA},$AV" >> $OUT
  sleep 5
done
