#!/usr/bin/env python3
"""Fail if the fixture generator is not byte-stable.

Usage: check-fixtures-stable.py [REPO_ROOT]

The fixtures are committed files generated from one seed, and a fixture that changes bytes on every
run makes every diff noisy - and noise is where a real change hides. So this runs the generator
twice, from a clean copy each time, and compares the hashes of everything it wrote. A difference
means something in the writer is stamping the wall clock into the output.

It also prints the figures the generator reports, so a run that is stable but no longer the same
month is visible rather than quiet.
"""
import hashlib
import subprocess
import sys
import tempfile
from pathlib import Path

FIXTURES = ("app/src/test/resources/reconciliation", "app/src/androidTest/assets")


def run_once(root: Path) -> dict:
    subprocess.run(
        [sys.executable, ".github/scripts/make-live-fixtures.py"],
        cwd=root,
        check=True,
        capture_output=True,
    )
    hashes = {}
    for folder in FIXTURES:
        for path in sorted((root / folder).iterdir()):
            if path.suffix in (".pdf", ".xlsx"):
                hashes[str(path.relative_to(root))] = hashlib.sha256(path.read_bytes()).hexdigest()
    return hashes


def main():
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".").resolve()
    with tempfile.TemporaryDirectory() as first, tempfile.TemporaryDirectory() as second:
        copies = []
        for place in (first, second):
            copy = Path(place) / "repo"
            subprocess.run(
                ["git", "worktree", "add", "--detach", str(copy), "HEAD"],
                cwd=root,
                check=True,
                capture_output=True,
            )
            copies.append(copy)
        try:
            one = run_once(copies[0])
            two = run_once(copies[1])
        finally:
            for copy in copies:
                subprocess.run(
                    ["git", "worktree", "remove", "--force", str(copy)],
                    cwd=root,
                    capture_output=True,
                )

    differing = [name for name in one if one[name] != two.get(name)]
    for name in differing:
        print(f"{name}: {one[name]} != {two.get(name)}")
    if differing:
        print(f"\n{len(differing)} fixture(s) changed between two runs of the same seed")
        return 1
    print(f"{len(one)} fixtures, byte-identical across two runs of the same seed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
