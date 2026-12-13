#!/usr/bin/env bash
set -euo pipefail

OUT="${1:-soak_metrics.csv}"
echo "timestamp,battery_pct,temp_c,pss_kb,wakelock_held" > "$OUT"
while true; do
  TS=$(date -u +"%Y-%m-%dT%H:%M:%SZ")
  BAT=$(adb shell dumpsys battery | tr -d '\r')
  PCT=$(echo "$BAT" | awk '/level:/ {print $2}')
  TEMP=$(echo "$BAT" | awk '/temperature:/ {printf "%.1f", $2/10}')
  PSS=$(adb shell dumpsys meminfo com.cavefm | awk '/TOTAL PSS:/ {print $3; exit}')
  WL=$(adb shell dumpsys power | grep -q "CaveFM:RadioDirectorWakeLock" && echo 1 || echo 0)
  echo "$TS,$PCT,$TEMP,${PSS:-0},$WL" | tee -a "$OUT"
  sleep 300
done
