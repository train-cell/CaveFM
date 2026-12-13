#!/usr/bin/env bash
set -euo pipefail

fail_if_match() {
  local label="$1"
  shift
  if "$@"; then
    echo "FAIL: $label"
    exit 1
  fi
  echo "PASS: $label"
}

echo "[1/6] Running ktlintCheck..."
./gradlew :app:ktlintCheck --console=plain

echo "[2/6] Running Skeptical TDD Unit & Integration Suite..."
./gradlew :app:testDebugUnitTest --console=plain

echo "[3/6] Running Android Lint..."
./gradlew :app:lintDebug --console=plain

echo "[4/6] Building Debug APK..."
./gradlew :app:assembleDebug --console=plain

echo "[5/6] Running Security, ToS & Open-Source Hygiene Scans..."
fail_if_match "No hardcoded secrets" \
  git grep -nE "AIza[0-9A-Za-z_-]{20,}|SPOTIFY_CLIENT_SECRET[[:space:]]*=|sk-[A-Za-z0-9]{20,}" -- ':!app/src/test/' ':!scripts/verify_all.sh' ':!.github/workflows/ci.yml'
fail_if_match "Spotify 2026 endpoint compliance" \
  rg -n "(audio-features|/recommendations|/top-tracks)" app/src/main/
fail_if_match "Parody skit terminology clean" \
  rg -in "\b(fake_ad|play_ad|ad_every_n|commercials)\b" app/src/main/
fail_if_match "ToS wording clean" \
  rg -in "(multiple free accounts|bypass.*quota|farm.*keys|circumvent.*limit)" README.md app/src/main/
fail_if_match "Strict 100% Native Android APK scope" \
  rg -in "(termux|macrodroid|ffmpeg|soloist|fish_audio|omlx|telegram_bot|icecast)" app/src/main/
fail_if_match "Package/applicationId trademark hygiene" \
  rg -n "(alexa|spotify|gta)" app/build.gradle.kts

echo "[6/6] Checking Modular File Size Cap (<300 LOC)..."
OVER=$(find app/src -name "*.kt" -exec wc -l {} + | awk '$1 >= 300 && $2 != "total"')
if [[ -n "$OVER" ]]; then
  echo "FAIL: Files >= 300 LOC:"
  echo "$OVER"
  exit 1
fi
find app/src/main/java -name "*.kt" -exec wc -l {} + | sort -nr | head -n 10

echo "ALL VERIFICATION GATES PASSED."
