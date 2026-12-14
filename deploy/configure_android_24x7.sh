#!/usr/bin/env bash
set -euo pipefail

# Configure any dedicated Android 8.0+ device (Pixel, Samsung, Xiaomi, OnePlus, etc.)
# for safe 24/7 headless CaveFM + Spotify playback over Bluetooth A2DP.
# OEM-specific Samsung settings are applied safely with fallback no-ops on other brands.
# Run once over USB with ADB Debugging enabled; safe to re-run idempotently.

PACKAGES=("com.cavefm" "com.spotify.music")

DEVICE_COUNT=$(adb devices | awk 'NR>1 && $2=="device" {count++} END {print count+0}')
if [[ "$DEVICE_COUNT" -lt 1 ]]; then
  echo "ERROR: No authorized Android device detected via ADB."
  exit 1
fi

echo "[1/4] Configuring 24/7 battery protection (80% cap & slow charge where supported)..."
adb shell settings put global protect_battery 1 >/dev/null 2>&1 || true
adb shell settings put global battery_protection_threshold 80 >/dev/null 2>&1 || true
adb shell settings put system super_fast_charging 0 >/dev/null 2>&1 || true
adb shell settings put system adaptive_fast_charging 0 >/dev/null 2>&1 || true
adb shell settings put system wireless_fast_charging 0 >/dev/null 2>&1 || true
adb shell settings put global low_power 0 >/dev/null 2>&1 || true
adb shell settings put global adaptive_battery_management_enabled 0 >/dev/null 2>&1 || true
adb shell settings put global app_auto_restriction_enabled false >/dev/null 2>&1 || true

echo "[2/4] Protecting display (AOD/screensaver/charging text OFF, 2m sleep)..."
adb shell settings put system aod_mode 0 >/dev/null 2>&1 || true
adb shell settings put system aod_charging_mode 0 >/dev/null 2>&1 || true
adb shell settings put system charging_info_always 0 >/dev/null 2>&1 || true
adb shell settings put secure doze_always_on 0 >/dev/null 2>&1 || true
adb shell settings put secure screensaver_activate_on_sleep 0 >/dev/null 2>&1 || true
adb shell settings put global stay_on_while_plugged_in 0 >/dev/null 2>&1 || true
adb shell settings put system screen_off_timeout 120000 >/dev/null 2>&1 || true

echo "[3/4] Silencing system/notification/charging chimes (keeping media audio)..."
adb shell settings put global power_sounds_enabled 0 >/dev/null 2>&1 || true
adb shell settings put system lockscreen_sounds_enabled 0 >/dev/null 2>&1 || true
adb shell settings put system sound_effects_enabled 0 >/dev/null 2>&1 || true
adb shell cmd media_session volume --stream 5 --set 0 >/dev/null 2>&1 || true
adb shell cmd media_session volume --stream 1 --set 0 >/dev/null 2>&1 || true
adb shell cmd media_session volume --stream 2 --set 0 >/dev/null 2>&1 || true

echo "[4/4] Hardening Wi-Fi & background execution for CaveFM + Spotify..."
adb shell settings put global wifi_sleep_policy 2 >/dev/null 2>&1 || true
for pkg in "${PACKAGES[@]}"; do
  adb shell dumpsys deviceidle whitelist "+$pkg" >/dev/null 2>&1 || true
  adb shell cmd appops set "$pkg" RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true
  adb shell cmd appops set "$pkg" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true
  adb shell cmd appops set "$pkg" WAKE_LOCK allow >/dev/null 2>&1 || true
  adb shell cmd appops set "$pkg" AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore >/dev/null 2>&1 || true
  adb shell cmd app_hibernation set-state "$pkg" false >/dev/null 2>&1 || true
done

echo "Done! Your dedicated Android device is hardened for 24/7 screen-off CaveFM playback."
