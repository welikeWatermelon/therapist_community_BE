#!/bin/bash
# loadgen 자원: k6/node RSS, 가용 메모리, SUT로 맺힌 ESTABLISHED 수
OUT=$1; echo "time,k6_rss_mb,node_rss_mb,avail_mb,cpu_idle,established" > $OUT
while true; do
  K=$(ps -C k6 -o rss= | awk "{s+=\$1}END{printf \"%d\", s/1024}")
  N=$(ps -C node -o rss= | awk "{s+=\$1}END{printf \"%d\", s/1024}")
  A=$(awk "/MemAvailable/{printf \"%d\", \$2/1024}" /proc/meminfo)
  I=$(vmstat 1 2 | tail -1 | awk "{print \$15}")
  E=$(ss -Htn state established dst 172.31.11.19 | wc -l)
  echo "$(date +%H:%M:%S),$K,$N,$A,$I,$E" >> $OUT; sleep 5
done
