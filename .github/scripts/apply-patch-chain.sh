#!/usr/bin/env bash
# The release build does not build the commit as it is: it applies a chain of patches first, and
# the tree that ships only exists after them. 1-24-release-build-v2.yml carries those commands as
# four inline steps, so a workflow that builds a branch without repeating them builds a tree that
# was never meant to compile - Artifacts.kt:163 has `target.delete()` in the commit and
# `file.delete()` only after 5-final9.patch.
#
# This script is that same chain, in the same order, with the same commands. The emulator workflow
# calls it before it builds, so a branch can be built and tested the way it will be released.
set -euo pipefail

# A branch that already carries the patched code must not be patched again: the chain exists to
# build a tree that was never meant to compile as it stands, and re-applying it to a tree that
# already has it fails on every hunk. `apply` here means "make sure this patch is in the tree",
# which is what every caller actually wants: skip when it is already there, fail when neither
# direction applies (that is a real conflict, and silence about it is what this chain exists to
# prevent).
apply() {
  local patch="$1"
  if git apply --check "$patch" 2>/dev/null; then
    git apply "$patch"
    return 0
  fi
  if git apply --reverse --check "$patch" 2>/dev/null; then
    echo "already applied: $patch"
    return 0
  fi
  echo "::error::$patch applies neither forward nor in reverse; the tree has drifted from it"
  git apply "$patch"
}

# 1. the branch base patches
apply .github/patches/5-final9.patch
apply "$(ls *chat-visibility*.patch | head -1)"
echo "base patches applied"

# 2. the source patch, kept byte for byte as 1-24-release-build-v2.yml writes it to /tmp/src.patch
apply .github/patches/0-source.patch
echo "source patch applied"

# 3. the design patch, after staging what is already there
if [ ! -f .github/patches/1-design.patch ]; then
  echo "::error::the design patch is not in the tree"
  exit 1
fi
git add -A
git status --short
apply .github/patches/1-design.patch
echo "design patch applied"

# 4. every extra patch, in numeric order
shopt -s nullglob
mapfile -t PATCHES < <(ls .github/patches/*extra-*.patch | sort -t- -k2 -n)
printf 'order: %s\n' "${PATCHES[@]}"
for p in "${PATCHES[@]}"; do echo "applying $p"; apply "$p"; done
echo "patch chain applied"
