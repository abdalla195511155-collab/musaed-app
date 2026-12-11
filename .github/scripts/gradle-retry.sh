#!/usr/bin/env bash
# Runs a Gradle command and retries a bounded number of times when the failure is a dependency
# download. Shared runners get rate limited by Maven Central (429), and that is infrastructure,
# never a test result: it must not be reported as a failing test.
set -uo pipefail
max=${GRADLE_ATTEMPTS:-3}
attempt=1
while [ "$attempt" -le "$max" ]; do
  log=$(mktemp)
  "$@" 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  if [ "$status" -eq 0 ]; then
    exit 0
  fi
  if grep -qE "429 Too Many Requests|Could not GET|Could not resolve|Connection reset|Read timed out" "$log" \
     && [ "$attempt" -lt "$max" ]; then
    echo "::warning::Dependency download failed on attempt $attempt of $max (infrastructure, not a test); retrying"
    sleep $((attempt * 20))
    attempt=$((attempt + 1))
    continue
  fi
  if grep -qE "429 Too Many Requests|Could not GET" "$log"; then
    echo "::error::Gave up after $attempt attempt(s) because dependencies could not be downloaded. This is not a test failure."
  fi
  exit "$status"
done
