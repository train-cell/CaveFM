#!/usr/bin/env bash
set -euo pipefail

APP_ID="com.cavefm"
APK_PATH="app/build/outputs/apk/debug/app-debug.apk"

echo "[1/4] Verifying connected Galaxy S22 via ADB..."
DEVICE_COUNT=$(adb devices | awk 'NR>1 && $2=="device" {count++} END {print count+0}')
if [[ "$DEVICE_COUNT" -lt 1 ]]; then
  echo "ERROR: No authorized Android device detected. Enable USB Debugging and authorize this host."
  exit 1
fi
adb devices -l

echo "[2/4] Building CaveFM debug APK..."
./gradlew :app:assembleDebug --console=plain

echo "[3/4] Installing APK onto Galaxy S22..."
adb install -r -t "$APK_PATH"

echo "[4/4] Checking battery optimization whitelist..."
if adb shell dumpsys deviceidle whitelist | grep -q "$APP_ID"; then
  echo "OK: $APP_ID is whitelisted from Doze."
else
  echo "NOTICE: Whitelist $APP_ID and com.spotify.music in Settings -> Apps -> Battery -> Unrestricted."
fi

echo "Done! Launch CaveFM on your S22, connect Spotify & Gemini key, pair Bluetooth speaker, and unplug USB."
