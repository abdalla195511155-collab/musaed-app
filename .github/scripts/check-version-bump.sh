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
  # A lookup that fails is not a repository with no releases. On 2026-12-17 this printed "no
  # published release found; 1.56 is the first" in the 1.56 release job, where 1.55.1 was
  # published and newer than nothing: the gh call had come back empty, the stderr was thrown away,
  # and the guard passed a version it never compared. It now fails closed and says which call
  # failed, and only a repository that two different calls both report as empty is a first release.
  if ! listed=$(gh release list --limit 1 --json tagName --jq '.[0].tagName' 2>&1); then
    echo "check-version-bump: could not read the published releases, so $version cannot be compared: $listed" >&2
    exit 3
  fi
  tag=$(printf '%s' "$listed" | tr -d '[:space:]')
  if [ -z "$tag" ]; then
    if ! second=$(gh api "repos/${GITHUB_REPOSITORY:-}/releases?per_page=1" --jq '.[0].tag_name' 2>&1); then
      echo "check-version-bump: gh release list returned nothing and the releases API failed: $second" >&2
      exit 3
    fi
    tag=$(printf '%s' "$second" | tr -d '[:space:]')
  fi
fi

if [ -z "$tag" ]; then
  # Two calls agree there is nothing published: any version is newer than nothing.
  echo "check-version-bump: no published release found by either call; $version is the first"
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
