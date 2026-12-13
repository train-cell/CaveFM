#!/usr/bin/env bash
set -euo pipefail

echo "Streaming CaveFM logs (Ctrl+C to stop)..."
adb logcat -v time -s CaveFM:V AndroidRuntime:E AudioService:W MediaFocusControl:I
