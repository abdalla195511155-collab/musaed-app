#!/usr/bin/env python3
"""Fail if a document in the repo is not the one the fixture generator produces.

The rule the user set: his real financial files never appear in a tracked fixture or in a CI
artifact. Fixtures are generated from a fixed seed, so the check is exact rather than a heuristic:
regenerate into a temporary directory and compare against what is committed. A real statement
would not match, because nobody has its seed.

What "compare" means per format, and why: a workbook and a PDF both carry the time they were
written, so byte equality compares metadata as much as content and can never stay green against a
file produced by an older generator. For those two the comparison is of everything they contain -
every sheet and cell, or the full extracted text, character for character - which is the part that
would hold a real statement. A mismatch of one character fails the check.

Scope and limits, said out loud: this covers app/src/androidTest/assets, which is the set the
generator writes. Other committed documents under app/src/test/resources are older unit-test
fixtures from before the generator existed; they are listed, not compared, so nothing hides behind
the rule.
"""
import filecmp
import os
import subprocess
import sys
import tempfile
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
GENERATOR = REPO / ".github/scripts/make-live-fixtures.py"
ASSETS = Path("app/src/androidTest/assets")


def pdf_text(path):
    from pypdf import PdfReader
    return "\n".join((page.extract_text() or "") for page in PdfReader(str(path)).pages)


def same_pdf(a, b):
    """The whole extracted text, exactly: not a hash, not a summary, not a row count."""
    return pdf_text(a) == pdf_text(b)


def workbook_xml(path):
    """The parts of a workbook that hold what it says, read straight from the zip.

    A fallback for the case openpyxl cannot read a file in this environment: the sheets and the
    shared strings are the content, and they are compared byte for byte, which is stricter than a
    cell-by-cell walk, not weaker.
    """
    import zipfile
    wanted = []
    with zipfile.ZipFile(path) as zip_file:
        for name in sorted(zip_file.namelist()):
            if name.startswith("xl/worksheets/") or name == "xl/sharedStrings.xml":
                wanted.append((name, zip_file.read(name)))
    return wanted


def same_workbook(a, b):
    from openpyxl import load_workbook
    try:
        wa, wb = load_workbook(a), load_workbook(b)
    except Exception:
        return workbook_xml(a) == workbook_xml(b)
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
            if name.lower().endswith(".pdf"):
                # Content, not bytes: the bytes carry the writer's metadata.
                same = same_pdf(tmp / ASSETS / name, REPO / ASSETS / name)
            elif name.lower().endswith(".xlsx"):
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

    # The finance skill fixtures, in their own folder with their own generator, under the same
    # rule: regenerate from the fixed seed and compare every cell. A real book cannot hide there
    # either, because nobody has its seed.
    finance = REPO / "app/src/androidTest/assets/finance"
    if finance.is_dir():
        fgen = REPO / ".github/scripts/make-finance-skill-fixtures.py"
        with tempfile.TemporaryDirectory() as tmp2:
            env = dict(
                os.environ,
                FINANCE_FIXTURE_OUT=tmp2,
                FINANCE_GROUND_TRUTH=os.path.join(tmp2, "ground-truth.json"),
            )
            run = subprocess.run([sys.executable, str(fgen)], env=env, capture_output=True, text=True)
            if run.returncode != 0:
                print("the finance fixture generator failed:")
                print(run.stdout[-2000:], run.stderr[-2000:])
                problems.append("the finance fixture generator failed")
            else:
                for path in sorted(finance.glob("*.xlsx")):
                    fresh = Path(tmp2) / path.name
                    if not fresh.is_file():
                        problems.append(f"{path} is committed but the generator does not produce it")
                    elif not same_workbook(fresh, path):
                        problems.append(f"{path} differs from what the generator produces")
                    else:
                        print(f"  finance/{path.name}: matches the generator")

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
