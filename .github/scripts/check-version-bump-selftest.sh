#!/usr/bin/env bash
# The comparison the release guard makes, checked against the cases that matter.
#
# Run by the fast gate, so a guard that stops guarding is red on the same commit that broke it.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
guard="$here/check-version-bump.sh"
failures=0

expect() {
  # expect <want> <version> <tag> [label]
  local want="$1" version="$2" tag="$3" label="${4:-$2 vs $3}"
  local code=0
  "$guard" "$version" "$tag" >/dev/null 2>&1 || code=$?
  if [ "$want" = "pass" ] && [ "$code" -ne 0 ]; then
    echo "SELFTEST FAILED: $label should have passed, exited $code" >&2
    failures=$((failures + 1))
  elif [ "$want" = "fail" ] && [ "$code" -eq 0 ]; then
    echo "SELFTEST FAILED: $label should have been refused" >&2
    failures=$((failures + 1))
  else
    echo "ok: $label ($want)"
  fi
}

# A guard that cannot read the published version must refuse, not assume there is none: the 1.56
# release job printed "no published release found" over a published 1.55.1 and passed.
fake=$(mktemp -d)
trap 'rm -rf "$fake"' EXIT
cat > "$fake/gh" <<'FAKE'
#!/usr/bin/env bash
echo "HTTP 403: Resource not accessible by integration" >&2
exit 1
FAKE
chmod +x "$fake/gh"
code=0
PATH="$fake:$PATH" "$guard" "1.56" >/dev/null 2>&1 || code=$?
if [ "$code" -eq 3 ]; then
  echo "ok: an unreadable published version is refused (fail closed)"
else
  echo "SELFTEST FAILED: an unreadable published version exited $code, not 3" >&2
  failures=$((failures + 1))
fi

# And a repository that two calls agree is empty is still a first release.
cat > "$fake/gh" <<'FAKE'
#!/usr/bin/env bash
exit 0
FAKE
chmod +x "$fake/gh"
code=0
PATH="$fake:$PATH" "$guard" "1.56" >/dev/null 2>&1 || code=$?
if [ "$code" -eq 0 ]; then
  echo "ok: two empty answers are a first release"
else
  echo "SELFTEST FAILED: a repository with no releases exited $code, not 0" >&2
  failures=$((failures + 1))
fi

# The case that produced this guard: the same version built twice.
expect fail "1.54" "release-1.54-3143b8f" "the version already published"
# An older version, which is worse than the same one.
expect fail "1.53" "release-1.54-3143b8f" "an older version"
# The normal case.
expect pass "1.55" "release-1.54-3143b8f" "one past the published version"
# A patch release after a three-part version.
expect pass "1.51.3" "release-1.51.2-66ed163" "a patch past a three-part version"
expect fail "1.51.2" "release-1.51.2-66ed163" "the same three-part version"
# Ten is more than nine, which string comparison gets wrong.
expect pass "1.60" "release-1.54-3143b8f" "1.60 against 1.54"
expect fail "1.9" "release-1.54-3143b8f" "1.9 against 1.54"
# A longer version whose extra parts are zeros is the same version.
expect fail "1.54.0" "release-1.54-3143b8f" "1.54.0 against 1.54"

if [ "$failures" -ne 0 ]; then
  echo "check-version-bump selftest: $failures case(s) wrong" >&2
  exit 1
fi
echo "check-version-bump selftest: all cases behave"
