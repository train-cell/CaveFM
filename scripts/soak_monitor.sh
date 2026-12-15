#!/usr/bin/env bash
set -euo pipefail

# Session-stamped 24/7 soak telemetry monitor. Never overwrites prior sessions.
DEVICE=""
OUT=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --device) DEVICE="$2"; shift 2 ;;
    --out) OUT="$2"; shift 2 ;;
    -h|--help)
      echo "Usage: $0 [--device <serial>] [--out <file.csv>]"
      exit 0 ;;
    *) OUT="$1"; shift ;;
  esac
done

ADB=(adb)
if [[ -n "$DEVICE" ]]; then
  ADB=(adb -s "$DEVICE")
fi

STAMP=$(date -u +"%Y%m%d_%H%M%S")
OUT="${OUT:-soak_metrics_${STAMP}.csv}"

echo "Writing soak telemetry to $OUT"
echo "timestamp,battery_pct,temp_c,pss_kb,wakelock_held" > "$OUT"
while true; do
  TS=$(date -u +"%Y-%m-%dT%H:%M:%SZ")
  BAT=$("${ADB[@]}" shell dumpsys battery | tr -d '\r')
  PCT=$(echo "$BAT" | awk '/level:/ {print $2}')
  TEMP=$(echo "$BAT" | awk '/temperature:/ {printf "%.1f", $2/10}')
  PSS=$("${ADB[@]}" shell dumpsys meminfo com.cavefm | awk '/TOTAL PSS:/ {print $3; exit}')
  WL=$("${ADB[@]}" shell dumpsys power | grep -q "CaveFM:RadioDirectorWakeLock" && echo 1 || echo 0)
  echo "$TS,$PCT,$TEMP,${PSS:-0},$WL" | tee -a "$OUT"
  sleep 300
done
