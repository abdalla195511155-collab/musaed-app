#!/usr/bin/env bash
# Runs a Gradle command and retries a bounded number of times when the failure is a dependency
# download. Shared runners get rate limited by Maven Central (429), lose a repository for a
# minute, or fail to resolve a plugin artifact at all, and that is infrastructure, never a test
# result: it must not be reported as a failing test.
#
# The patterns are matched case-insensitively on purpose. Gradle writes both "Could not resolve
# all the artifacts" and "could not resolve plugin artifact", and the case-sensitive version of
# this script let the second one through as a real failure: the emulator gate went red on a
# plugin that simply had not downloaded, with no test having run at all.
set -uo pipefail
max=${GRADLE_ATTEMPTS:-3}
attempt=1
while [ "$attempt" -le "$max" ]; do
  log=$(mktemp)
  "$@" 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  if [ "$status" -eq 0 ]; then
    rm -f "$log"
    exit 0
  fi
  if grep -qiE "429 Too Many Requests|Could not GET|Could not resolve|could not resolve plugin artifact|UnknownPluginException|was not found in any of the following sources|No cached version|offline mode|Connection reset|Read timed out|Could not download" "$log" \
     && [ "$attempt" -lt "$max" ]; then
    echo "::warning::Dependency or plugin download failed on attempt $attempt of $max (infrastructure, not a test); retrying"
    sleep $((attempt * 20))
    attempt=$((attempt + 1))
    rm -f "$log"
    continue
  fi
  if grep -qiE "429 Too Many Requests|Could not GET|Could not resolve|could not resolve plugin artifact|UnknownPluginException|was not found in any of the following sources|No cached version|offline mode|Could not download" "$log"; then
    echo "::error::Gave up after $attempt attempt(s) because dependencies or a plugin could not be downloaded. This is not a test failure: no test result was produced."
  fi
  rm -f "$log"
  exit "$status"
done
