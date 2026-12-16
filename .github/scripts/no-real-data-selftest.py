#!/usr/bin/env python3
"""Prove the fixture guard still bites.

A guard nobody has seen fail is not a guard. This builds a throwaway copy of the repository's
guard, its generator and its fixtures, then breaks them on purpose twice: a fixture whose content
is swapped for another file's, and a fixture the generator does not produce. The guard has to pass
on the honest copy and fail on both broken ones.
"""
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
ASSETS = Path("app/src/androidTest/assets")
GUARD = Path(".github/scripts/no-real-data.py")
GENERATOR = Path(".github/scripts/make-live-fixtures.py")


def build(tmp: Path) -> None:
    (tmp / GUARD).parent.mkdir(parents=True, exist_ok=True)
    (tmp / ASSETS).mkdir(parents=True, exist_ok=True)
    shutil.copy2(REPO / GUARD, tmp / GUARD)
    shutil.copy2(REPO / GENERATOR, tmp / GENERATOR)
    for item in (REPO / ASSETS).iterdir():
        if item.is_file():
            shutil.copy2(item, tmp / ASSETS / item.name)


def run_guard(tmp: Path) -> int:
    done = subprocess.run([sys.executable, str(tmp / GUARD)], capture_output=True, text=True)
    return done.returncode


def main() -> int:
    failures = []
    with tempfile.TemporaryDirectory() as raw:
        tmp = Path(raw)
        build(tmp)

        honest = run_guard(tmp)
        print(f"the committed fixtures: {'pass' if honest == 0 else 'FAIL'} (exit {honest})")
        if honest != 0:
            failures.append("the guard rejected the committed fixtures, so nothing below means anything")

        # 1. A fixture whose content is another fixture's: real data in a file the generator did
        #    not write that way. The text differs, so the guard has to notice.
        source = tmp / ASSETS / "statement-september-2026.pdf"
        target = tmp / ASSETS / "statement-august-september-2026.pdf"
        original = target.read_bytes()
        shutil.copy2(source, target)
        swapped = run_guard(tmp)
        print(f"a swapped fixture: {'rejected' if swapped != 0 else 'NOT REJECTED'} (exit {swapped})")
        if swapped == 0:
            failures.append("a swapped PDF passed the guard")
        target.write_bytes(original)

        # 2. A document in the fixtures folder that the generator never produces.
        extra = tmp / ASSETS / "statement-october-2026.pdf"
        shutil.copy2(source, extra)
        unlisted = run_guard(tmp)
        print(f"an unlisted fixture: {'rejected' if unlisted != 0 else 'NOT REJECTED'} (exit {unlisted})")
        if unlisted == 0:
            failures.append("a fixture the generator does not produce passed the guard")
        extra.unlink()

        # 3. Back to the honest tree: the guard has to pass again, or the two failures above prove
        #    only that it always fails.
        restored = run_guard(tmp)
        print(f"after restoring: {'pass' if restored == 0 else 'FAIL'} (exit {restored})")
        if restored != 0:
            failures.append("the guard stayed red after the fixture was restored")

    if failures:
        print("\nFAILED:")
        for problem in failures:
            print("  - " + problem)
        return 1
    print("\nthe guard passes what it should and fails what it must")
    return 0


if __name__ == "__main__":
    sys.exit(main())
