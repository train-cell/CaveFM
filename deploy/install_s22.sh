#!/usr/bin/env bash
set -euo pipefail

echo "[1/3] Checking connected Galaxy S22 via ADB..."
adb devices

echo "[2/3] Building CaveFM debug APK..."
./gradlew :app:assembleDebug

echo "[3/3] Installing CaveFM APK onto Galaxy S22..."
adb install -r app/build/outputs/apk/debug/app-debug.apk

echo "Installed! Open CaveFM on your S22, connect Spotify & Gemini key, pair Bluetooth speaker, and tap START STATION."