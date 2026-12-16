#!/usr/bin/env bash
# Install the published APK on the emulator that is already running and photograph it opening.
#
# The owner installs the release asset, not a rebuild of it, so the proof has to come from that
# same file. The emulator action stops the device when its script ends, so this runs inside that
# script; and the action passes each line to `sh -c` separately, so the caller keeps this to one
# line and the logic lives here.
set -uo pipefail

url="${RELEASE_APK_URL:-}"
if [ -z "$url" ]; then
  echo "no release_apk_url given: nothing to install"
  exit 0
fi

mkdir -p screenshots
if ! curl -sSL "$url" -o /tmp/published.apk; then
  echo "::warning::the published APK could not be downloaded"
  exit 0
fi
echo "published apk: $(stat -c%s /tmp/published.apk) bytes from $url"

adb uninstall dev.musaed.app >/dev/null 2>&1 || true
if ! adb install -r /tmp/published.apk; then
  echo "::warning::the published APK did not install"
  exit 0
fi
adb shell am start -n dev.musaed.app/.MainActivity >/dev/null 2>&1 || true
sleep 15
adb exec-out screencap -p > screenshots/20-published-build-opened.png || true
echo "--- the installed package ---"
adb shell dumpsys package dev.musaed.app | grep -E "versionCode|versionName" | head -3 || true
ls -l screenshots/20-published-build-opened.png 2>/dev/null || true
