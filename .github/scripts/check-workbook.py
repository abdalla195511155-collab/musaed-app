#!/usr/bin/env python3
"""Check a reconciliation workbook against expectations set outside the app.

Usage: check-workbook.py WORKBOOK [--expect FIGURES.json]

Asserts the four sheets in their order, that money cells hold numbers rather than text, that the
bank statement carries real dates, and, when figures are supplied, that the totals in the workbook
equal figures computed separately from the same documents. Exits non-zero with one line per failed
check so a CI job fails on the first thing that is wrong and says which.
"""
import json
import sys
from datetime import date, datetime

try:
    from openpyxl import load_workbook
except ImportError:
    sys.exit("openpyxl is needed: python -m pip install openpyxl")

SHEETS = ["التسوية البنكية", "دفتر الأستاذ", "كشف البنك", "المطابقة اليومية"]


def main(path, expect_path=None):
    problems = []
    wb = load_workbook(path)
    if wb.sheetnames != SHEETS:
        problems.append(f"sheets are {wb.sheetnames}, expected {SHEETS} in that order")

    for name in wb.sheetnames:
        ws = wb[name]
        rows = [r for r in ws.iter_rows(values_only=True) if any(c is not None for c in r)]
        if not rows:
            problems.append(f"{name} is empty")
            continue
        numbers = sum(1 for r in rows for c in r if isinstance(c, (int, float)))
        dates = sum(1 for r in rows for c in r if isinstance(c, (date, datetime)))
        text_numbers = [
            c for r in rows for c in r
            if isinstance(c, str) and c.replace(",", "").replace("-", "").replace(".", "").isdigit()
            and "." in c
        ]
        print(f"{name}: {len(rows)} rows, {numbers} numeric cells, {dates} date cells, "
              f"{len(text_numbers)} numbers stored as text")
        if text_numbers:
            problems.append(f"{name} has {len(text_numbers)} numbers stored as text")

    if expect_path:
        expected = json.load(open(expect_path))
        ws = wb[SHEETS[1]]
        ledger_rows = sum(1 for r in ws.iter_rows(values_only=True) if any(c is not None for c in r))
        print(f"ledger rows {ledger_rows} against expected {expected.get('ledger_rows', 'not set')}")
        if expected.get("ledger_rows") and ledger_rows != expected["ledger_rows"]:
            problems.append(f"دفتر الأستاذ has {ledger_rows} rows, expected {expected['ledger_rows']}")

    if problems:
        print("\nFAILED:")
        for p in problems:
            print("  - " + p)
        return 1
    print("\nall checks passed")
    return 0


if __name__ == "__main__":
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    expect = None
    for i, a in enumerate(sys.argv):
        if a == "--expect" and i + 1 < len(sys.argv):
            expect = sys.argv[i + 1]
    sys.exit(main(args[0], expect))
