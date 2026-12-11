#!/usr/bin/env bash
# Proves what gradle-retry.sh does, because a retry rule nobody tests is a wish.
#
# Two cases, both taken from real runs:
#  1. The plugin artifact did not download ("could not resolve plugin artifact", lowercase). The
#     emulator gate went red on exactly this with no test having run. It has to be retried.
#  2. A test failed. It must not be retried and must not be called infrastructure.
set -uo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fail=0

make_fake() {
  local name=$1 first=$2 second=$3
  cat > "$work/$name" <<FAKE
#!/usr/bin/env bash
count=\$(cat "$work/$name.count" 2>/dev/null || echo 0)
count=\$((count + 1))
echo "\$count" > "$work/$name.count"
if [ "\$count" -eq 1 ]; then
  printf '%s\n' "$first"
  exit 1
fi
printf '%s\n' "$second"
exit 0
FAKE
  chmod +x "$work/$name"
}

# 1. Infrastructure failure, then success: retried, exits 0.
make_fake gradle-infra \
  "Plugin [id: 'com.chaquo.python', version: '17.2.0', apply: false] was not found in any of the following sources: could not resolve plugin artifact 'com.chaquo.python:com.chaquo.python.gradle.plugin:17.2.0'" \
  "BUILD SUCCESSFUL"
GRADLE_ATTEMPTS=2 bash "$here/gradle-retry.sh" "$work/gradle-infra" > "$work/out1.txt" 2>&1
status=$?
attempts=$(cat "$work/gradle-infra.count")
if [ "$status" -ne 0 ] || [ "$attempts" -ne 2 ]; then
  echo "FAIL: a plugin download failure was not retried (status=$status attempts=$attempts)"
  cat "$work/out1.txt"
  fail=1
else
  echo "ok: a plugin download failure is retried and the second attempt wins"
fi

# 2. A real test failure: not retried, non-zero exit, and said to be not infrastructure.
make_fake gradle-test \
  "There were failing tests. See the report at: file:///build/reports/tests/testDebugUnitTest/index.html" \
  "BUILD SUCCESSFUL"
GRADLE_ATTEMPTS=2 bash "$here/gradle-retry.sh" "$work/gradle-test" > "$work/out2.txt" 2>&1
status=$?
attempts=$(cat "$work/gradle-test.count")
if [ "$status" -eq 0 ] || [ "$attempts" -ne 1 ]; then
  echo "FAIL: a failing test was retried or reported as success (status=$status attempts=$attempts)"
  cat "$work/out2.txt"
  fail=1
elif grep -q "not a test failure" "$work/out2.txt"; then
  echo "FAIL: a real test failure was labelled infrastructure"
  cat "$work/out2.txt"
  fail=1
else
  echo "ok: a failing test is not retried and is not called infrastructure"
fi

exit "$fail"
