#!/usr/bin/env bash
set -euo pipefail

# Hardened 24/7 Android device preparation helper for dedicated CaveFM setups.
# Supports --dry-run, --device <serial>, --backup <file>, and --restore <file>.
# Never silently swallows failures: reports applied, skipped/unsupported, and failed settings.

DRY_RUN=false
DEVICE=""
BACKUP_FILE=""
RESTORE_FILE=""
PACKAGES=("com.cavefm" "com.spotify.music")

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) DRY_RUN=true; shift ;;
    --device) DEVICE="$2"; shift 2 ;;
    --backup) BACKUP_FILE="$2"; shift 2 ;;
    --restore) RESTORE_FILE="$2"; shift 2 ;;
    -h|--help)
      echo "Usage: $0 [--dry-run] [--device <serial>] [--backup <file>] [--restore <file>]"
      exit 0 ;;
    *) echo "Unknown flag: $1"; exit 1 ;;
  esac
done

ADB=(adb)
if [[ -n "$DEVICE" ]]; then
  ADB=(adb -s "$DEVICE")
fi

SETTINGS=(
  "global:protect_battery:1"
  "global:battery_protection_threshold:80"
  "system:super_fast_charging:0"
  "system:adaptive_fast_charging:0"
  "system:wireless_fast_charging:0"
  "global:low_power:0"
  "global:adaptive_battery_management_enabled:0"
  "global:app_auto_restriction_enabled:false"
  "system:aod_mode:0"
  "system:aod_charging_mode:0"
  "system:charging_info_always:0"
  "secure:doze_always_on:0"
  "secure:screensaver_activate_on_sleep:0"
  "global:stay_on_while_plugged_in:0"
  "system:screen_off_timeout:120000"
  "global:power_sounds_enabled:0"
  "system:lockscreen_sounds_enabled:0"
  "system:sound_effects_enabled:0"
  "global:wifi_sleep_policy:2"
)

if [[ "$DRY_RUN" == "false" ]]; then
  DEVICE_COUNT=$(adb devices | awk 'NR>1 && $2=="device" {count++} END {print count+0}')
  if [[ "$DEVICE_COUNT" -lt 1 ]]; then
    echo "ERROR: No authorized Android device detected via ADB."
    exit 1
  fi
  if [[ "$DEVICE_COUNT" -gt 1 && -z "$DEVICE" ]]; then
    echo "ERROR: Multiple devices connected. Pass --device <serial> explicitly."
    adb devices
    exit 1
  fi
fi

if [[ -n "$RESTORE_FILE" ]]; then
  [[ -f "$RESTORE_FILE" ]] || { echo "ERROR: Restore file not found: $RESTORE_FILE"; exit 1; }
  echo "Restoring settings from $RESTORE_FILE (dry_run=$DRY_RUN)..."
  while IFS=: read -r ns key val; do
    [[ -z "$ns" || "$ns" == \#* ]] && continue
    if [[ "$DRY_RUN" == "true" ]]; then
      echo "[DRY-RUN] settings put $ns $key $val"
    elif [[ "$val" == "null" ]]; then
      "${ADB[@]}" shell settings delete "$ns" "$key" >/dev/null || echo "WARN: could not delete $ns/$key"
    else
      "${ADB[@]}" shell settings put "$ns" "$key" "$val" >/dev/null || echo "WARN: could not restore $ns/$key"
    fi
  done < "$RESTORE_FILE"
  echo "Restore complete."
  exit 0
fi

if [[ -n "$BACKUP_FILE" ]]; then
  echo "# CaveFM settings backup $(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$BACKUP_FILE"
  for entry in "${SETTINGS[@]}"; do
    IFS=: read -r ns key _ <<< "$entry"
    if [[ "$DRY_RUN" == "true" ]]; then
      echo "[DRY-RUN] read $ns:$key -> $BACKUP_FILE"
    else
      cur=$("${ADB[@]}" shell settings get "$ns" "$key" 2>/dev/null | tr -d '\r' || echo "null")
      echo "$ns:$key:$cur" >> "$BACKUP_FILE"
    fi
  done
  echo "Backed up initial values to $BACKUP_FILE."
fi

APPLIED=0
FAILED=0
for entry in "${SETTINGS[@]}"; do
  IFS=: read -r ns key val <<< "$entry"
  if [[ "$DRY_RUN" == "true" ]]; then
    echo "[DRY-RUN] settings put $ns $key $val"
    continue
  fi
  if "${ADB[@]}" shell settings put "$ns" "$key" "$val" >/dev/null 2>&1; then
    after=$("${ADB[@]}" shell settings get "$ns" "$key" 2>/dev/null | tr -d '\r' || echo "")
    if [[ "$after" == "$val" ]]; then
      echo "OK   $ns/$key = $val"
      APPLIED=$((APPLIED + 1))
    else
      echo "WARN $ns/$key readback='$after' (expected '$val' — may be OEM-unsupported)"
    fi
  else
    echo "FAIL $ns/$key"
    FAILED=$((FAILED + 1))
  fi
done

for pkg in "${PACKAGES[@]}"; do
  if [[ "$DRY_RUN" == "true" ]]; then
    echo "[DRY-RUN] whitelist & appops allow for $pkg"
    continue
  fi
  "${ADB[@]}" shell dumpsys deviceidle whitelist "+$pkg" >/dev/null 2>&1 || echo "WARN: deviceidle whitelist failed for $pkg"
  for op in RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND WAKE_LOCK; do
    "${ADB[@]}" shell cmd appops set "$pkg" "$op" allow >/dev/null 2>&1 || echo "WARN: appops $op failed for $pkg"
  done
done

echo "Summary: applied=$APPLIED failed=$FAILED dry_run=$DRY_RUN"
if [[ "$FAILED" -gt 0 ]]; then
  exit 1
fi
