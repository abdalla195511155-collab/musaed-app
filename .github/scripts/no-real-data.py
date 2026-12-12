#!/usr/bin/env python3
"""Fail if a document in the repo is not the one the fixture generator produces.

The rule the user set: his real financial files never appear in a tracked fixture or in a CI
artifact. Fixtures are generated from a fixed seed, so the check is exact rather than a heuristic:
regenerate into a temporary directory and compare bytes with what is committed. A real statement
would not match, because nobody has its seed.

Scope and limits, said out loud: this covers app/src/androidTest/assets, which is the set the
generator writes. Other committed documents under app/src/test/resources are older unit-test
fixtures from before the generator existed; they are listed, not compared, so nothing hides behind
the rule.
"""
import filecmp
import subprocess
import sys
import tempfile
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
GENERATOR = REPO / ".github/scripts/make-live-fixtures.py"
ASSETS = Path("app/src/androidTest/assets")


def same_workbook(a, b):
    from openpyxl import load_workbook
    wa, wb = load_workbook(a), load_workbook(b)
    if wa.sheetnames != wb.sheetnames:
        return False
    for name in wa.sheetnames:
        rows_a = list(wa[name].iter_rows(values_only=True))
        rows_b = list(wb[name].iter_rows(values_only=True))
        if rows_a != rows_b:
            return False
    return True


def main():
    problems = []
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        (tmp / ASSETS).mkdir(parents=True)
        run = subprocess.run([sys.executable, str(GENERATOR)], cwd=tmp,
                             capture_output=True, text=True)
        if run.returncode != 0:
            print("the fixture generator failed, so nothing can be compared:")
            print(run.stdout[-2000:], run.stderr[-2000:])
            return 1
        generated = sorted(p.name for p in (tmp / ASSETS).iterdir() if p.is_file())
        committed = sorted(p.name for p in (REPO / ASSETS).iterdir() if p.is_file())
        print(f"generator produces: {generated}")
        print(f"committed in {ASSETS}: {committed}")

        for name in committed:
            if name not in generated:
                problems.append(f"{ASSETS / name} is committed but the generator does not produce it")
                continue
            if name.lower().endswith(".xlsx"):
                # A workbook's bytes carry the time it was written, so the comparison is of what
                # is in it: the sheets and every cell, which is the part that would hold real data.
                same = same_workbook(tmp / ASSETS / name, REPO / ASSETS / name)
            else:
                same = filecmp.cmp(tmp / ASSETS / name, REPO / ASSETS / name, shallow=False)
            print(f"  {name}: {'matches the generator' if same else 'DIFFERS from the generator'}")
            if not same:
                problems.append(f"{ASSETS / name} differs from what the generator produces")
        for name in generated:
            if name not in committed:
                problems.append(f"the generator produces {name} but it is not committed")

    others = subprocess.run(
        ["git", "-C", str(REPO), "ls-files"],
        capture_output=True, text=True
    ).stdout.splitlines()
    documents = [f for f in others if f.lower().endswith((".pdf", ".xlsx", ".csv"))]
    outside = [f for f in documents if not f.startswith(str(ASSETS))]
    print("\ncommitted documents outside the generated set (listed, not compared):")
    for f in outside:
        print("  " + f)

    if problems:
        print("\nFAILED:")
        for p in problems:
            print("  - " + p)
        return 1
    print("\nno document outside the generator's output")
    return 0


if __name__ == "__main__":
    sys.exit(main())
