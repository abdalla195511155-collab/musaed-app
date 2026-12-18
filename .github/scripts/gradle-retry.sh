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

# Pin the JVM the build actually runs on, not the one on PATH.
#
# On 18 December 2026 a green build went red on identical code: the runner image started
# handing the build a JDK 25, and Kotlin 1.9 cannot parse its version string - the compile
# died with `java.lang.IllegalArgumentException: 25.0.5.1` from JavaVersion.parse before it
# compiled a line. Pinning the runner image stops the image moving; pinning the JVM here
# stops the build depending on whichever JDK the image happens to put on PATH. JAVA_HOME is
# the JDK the workflow set up, so the two are the same thing by construction.
GRADLE_JVM=()
if [ -n "${JAVA_HOME:-}" ]; then
  GRADLE_JVM=("-Dorg.gradle.java.home=$JAVA_HOME")
fi
max=${GRADLE_ATTEMPTS:-3}
attempt=1
while [ "$attempt" -le "$max" ]; do
  log=$(mktemp)
  # The gradle call carries the pinned JVM; anything else runs exactly as given.
  if [ "${1##*/}" = "gradlew" ]; then
    ./gradlew "${GRADLE_JVM[@]}" "${@:2}" 2>&1 | tee "$log"
  else
    "$@" 2>&1 | tee "$log"
  fi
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
