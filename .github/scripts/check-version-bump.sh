#!/usr/bin/env bash
# Refuses to build a release whose version is not strictly newer than the newest published one.
#
# The version is written as a flag in the release job's gradle command, and on 2026-12-16 that flag
# was left at the version that was already published: the build succeeded, the APK was stamped with
# the old number, and nothing in the run said so. A version that repeats is not a build failure
# anyone sees; it is a phone that will not update, found later by the person holding it.
#
# Usage:
#   check-version-bump.sh <version-name> [<newest-tag>]
#
# With no tag argument the newest release is read from the API, which is what the release job does.
# The selftest passes tags explicitly, so it needs no network.
set -euo pipefail

version="${1:-}"
tag="${2:-}"

if [ -z "$version" ]; then
  echo "check-version-bump: no version given" >&2
  exit 2
fi

if [ -z "$tag" ]; then
  tag=$(gh release list --limit 1 --json tagName --jq '.[0].tagName' 2>/dev/null || true)
fi

if [ -z "$tag" ]; then
  # Nothing published yet: any version is newer than nothing.
  echo "check-version-bump: no published release found; $version is the first"
  exit 0
fi

# A tag is `release-<version>-<sha>`; the version is what sits between them.
newest="${tag#release-}"
newest="${newest%-*}"

compare() {
  # Prints -1, 0 or 1 for $1 against $2, comparing dot-separated numbers component by component.
  local a="$1" b="$2" i max
  local -a as bs
  IFS='.' read -r -a as <<< "$a"
  IFS='.' read -r -a bs <<< "$b"
  max=${#as[@]}
  if [ ${#bs[@]} -gt "$max" ]; then max=${#bs[@]}; fi
  for ((i = 0; i < max; i++)); do
    local x="${as[i]:-0}" y="${bs[i]:-0}"
    if ! [[ "$x" =~ ^[0-9]+$ && "$y" =~ ^[0-9]+$ ]]; then
      echo "check-version-bump: '$a' or '$b' is not a dotted number" >&2
      exit 2
    fi
    if ((10#$x > 10#$y)); then echo 1; return; fi
    if ((10#$x < 10#$y)); then echo -1; return; fi
  done
  echo 0
}

result=$(compare "$version" "$newest")
if [ "$result" != "1" ]; then
  echo "check-version-bump: this build is $version and the newest release is $newest." >&2
  echo "A release has to carry a version strictly newer than the one already published," >&2
  echo "otherwise the APK it produces cannot replace what is on the phone." >&2
  exit 1
fi

echo "check-version-bump: $version is newer than the published $newest"
