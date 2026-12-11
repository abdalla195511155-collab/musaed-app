#!/usr/bin/env bash
# One Gradle invocation for the whole instrumented suite: the three-step split re-resolved the
# dependency graph three times in parallel and got rate limited by Maven Central. Warm the cache
# in a prior step, run offline here, and retry a bounded number of times if something is missing.
set -uo pipefail

# The emulator can drop off adb partway through; wait for it to be there and finished booting
# before Gradle starts, so a device that is not ready is a clear failure and not a test timeout.
adb wait-for-device
for _ in $(seq 1 60); do
  if [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
    break
  fi
  sleep 2
done
adb devices

ARGS=(connectedDebugAndroidTest --no-daemon --stacktrace
  -Pandroid.testInstrumentationRunnerArguments.package=dev.musaed.app
  -Pandroid.testInstrumentationRunnerArguments.timeout_msec=180000)

LOG=$(mktemp)
./gradlew "${ARGS[@]}" --offline 2>&1 | tee "$LOG"
STATUS=${PIPESTATUS[0]}

if [ "$STATUS" -ne 0 ] && grep -qE "offline mode|No cached version|Could not resolve" "$LOG"; then
  echo "::warning::The offline run needed something that was not cached; running online once"
  bash .github/scripts/gradle-retry.sh ./gradlew "${ARGS[@]}"
  STATUS=$?
fi

if [ "$STATUS" -ne 0 ] && grep -qE "429 Too Many Requests|Could not GET" "$LOG"; then
  echo "::error::The suite failed while downloading dependencies, not in a test."
fi

exit "$STATUS"
