#!/usr/bin/env bash
set -euo pipefail

echo "Streaming redacted CaveFM logs (Ctrl+C to stop)..."
adb logcat -v time -s CaveFM:V AndroidRuntime:E AudioService:W MediaFocusControl:I \
  | sed -E 's/AIza[0-9A-Za-z_-]+/AIza***REDACTED***/g; s/Bearer [0-9A-Za-z._-]+/Bearer ***REDACTED***/g'
