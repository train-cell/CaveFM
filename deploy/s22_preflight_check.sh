#!/usr/bin/env bash
set -euo pipefail

echo "=== CaveFM Galaxy S22 Pre-Flight Audit ==="
echo "Model:      $(adb shell getprop ro.product.model | tr -d '\r')"
echo "Android:    $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"

echo "--- Battery & Thermal Status ---"
adb shell dumpsys battery | grep -E "level:|temperature:|AC powered:|USB powered:|health:" | tr -d '\r'

echo "--- Spotify Installed ---"
adb shell pm list packages | grep -q "com.spotify.music" && echo "OK: Spotify installed" || echo "WARN: Spotify NOT installed"

echo "--- Doze Whitelist ---"
adb shell dumpsys deviceidle whitelist | grep -E "com.cavefm|com.spotify.music" || echo "WARN: Neither app whitelisted yet"

echo "--- Bluetooth A2DP Output ---"
adb shell dumpsys audio | grep -i "A2DP" | head -n 5 || echo "WARN: No A2DP output currently active"
