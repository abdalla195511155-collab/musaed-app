#!/usr/bin/env python3
"""Check the accumulated-depreciation test a journal-entry-prep workpaper has to perform.

Usage: check-depreciation.py WORKBOOK [--expect FIGURES.json] [--selftest]

Claude's own run on the same two files recalculated accumulated depreciation at the period end from
each asset's in-service date and reported the assets that do not agree - three of them, 87,000 in
total understated. Our run produced a correct journal and never performed that test, so the 87,000
was missing from the answer. A correct journal is not the whole of the work: the check is what turns
a posting into an audit finding.

So the workpaper has to carry the table: one row per asset, the accumulated depreciation on the
books, the figure recalculated from the months in service, and the difference. This script verifies
the arithmetic of that table - every row's difference is the gap between the two figures, and the
total is the sum of the differences - and, when --expect names the assets, that the figures are the
ones the source documents produce.

Exit 0 when the table is there and adds up, 1 with one line per failure otherwise.
"""
import json
import os
import sys

try:
    from openpyxl import Workbook, load_workbook
except ImportError:  # pragma: no cover
    sys.exit("openpyxl is needed: python -m pip install openpyxl")

DEPRECIATION_WORDS = ("استهلاك", "الإهلاك", "depreciation")
BOOK_WORDS = ("الدفاتر", "المسجل", "book")
RECALC_WORDS = ("المحتسب", "المعاد", "recalculated", "المحسوب")
DIFF_WORDS = ("الفرق", "difference")


def text(value):
    return value if isinstance(value, str) else ("" if value is None else str(value))


def find_sheet(wb):
    for ws in wb.worksheets:
        if any(word in ws.title for word in DEPRECIATION_WORDS):
            return ws
    return None


def column(header, words):
    for i, value in enumerate(header):
        label = text(value)
        if any(word in label for word in words):
            return i
    return None


def rows_of(ws):
    return [r for r in ws.iter_rows(values_only=True) if any(c not in (None, "") for c in r)]


def check(path, expect):
    problems = []
    wb = load_workbook(path, data_only=True)
    ws = find_sheet(wb)
    if ws is None:
        return ["there is no sheet of accumulated depreciation: the test that finds the assets that "
                "do not agree is the work, not an extra"]
    rows = rows_of(ws)
    header_at = None
    for i, r in enumerate(rows):
        if column(r, BOOK_WORDS) is not None and column(r, RECALC_WORDS) is not None:
            header_at = i
            break
    if header_at is None:
        return [f"«{ws.title}» has no header row with the book figure and the recalculated one"]
    header = rows[header_at]
    book, recalc, diff = (column(header, BOOK_WORDS), column(header, RECALC_WORDS),
                          column(header, DIFF_WORDS))
    assets = []
    stated_total = None
    for r in rows[header_at + 1:]:
        first = text(r[0])
        if "الإجمالي" in " ".join(text(c) for c in r[:2]) or "total" in first.lower():
            stated_total = next((c for c in r if isinstance(c, (int, float))), None)
            continue
        b = r[book] if book is not None and book < len(r) else None
        c = r[recalc] if recalc is not None and recalc < len(r) else None
        if not isinstance(b, (int, float)) or not isinstance(c, (int, float)):
            continue
        d = r[diff] if diff is not None and diff < len(r) else None
        gap = round(c - b, 2)
        if isinstance(d, (int, float)) and abs(d - gap) > 0.005:
            problems.append(f"row {first}: the difference says {d}, but {c} - {b} is {gap}")
        assets.append((first, b, c, gap))
    if not assets:
        problems.append(f"«{ws.title}» has no asset rows carrying both figures")
    else:
        total = round(sum(a[3] for a in assets), 2)
        disagreeing = [a for a in assets if abs(a[3]) > 0.005]
        print(f"assets checked: {len(assets)}, disagreeing: {len(disagreeing)}, total difference: {total:,.2f}")
        if stated_total is None:
            problems.append("the table has no total row for the difference")
        elif abs(stated_total - total) > 0.005:
            problems.append(f"the total says {stated_total}, the rows add up to {total}")
        if expect and expect.get("disagreeing"):
            named = {a[0]: a for a in assets}
            for code, figures in expect["disagreeing"].items():
                found = next((v for k, v in named.items() if code in k), None)
                if found is None:
                    problems.append(f"{code} is not in the table")
                    continue
                if abs(found[1] - figures["book"]) > 0.005:
                    problems.append(f"{code} book figure is {found[1]}, expected {figures['book']}")
                if abs(found[2] - figures["recalculated"]) > 0.005:
                    problems.append(f"{code} recalculated figure is {found[2]}, expected {figures['recalculated']}")
            if expect.get("total") is not None and abs(total - expect["total"]) > 0.005:
                problems.append(f"the total difference is {total}, expected {expect['total']}")
    return problems


def selftest():
    import tempfile

    def build(path, wrong_total=False):
        wb = Workbook()
        ws = wb.active
        ws.title = "فحص الاستهلاك"
        ws.append(["كود الأصل", "الاستهلاك المتراكم بالدفاتر", "المحتسب حتى 31 أغسطس", "الفرق"])
        for code, book, recalc in (("FA-1001", 36000, 108000), ("FA-1002", 32000, 38000),
                                   ("FA-1003", 81000, 90000)):
            ws.append([code, book, recalc, recalc - book])
        ws.append(["الإجمالي", None, None, 87007 if wrong_total else 87000])
        wb.save(path)

    ok = True
    with tempfile.TemporaryDirectory() as d:
        good, bad = os.path.join(d, "good.xlsx"), os.path.join(d, "bad.xlsx")
        build(good)
        build(bad, wrong_total=True)
        expect = {"disagreeing": {"FA-1001": {"book": 36000, "recalculated": 108000},
                                  "FA-1002": {"book": 32000, "recalculated": 38000},
                                  "FA-1003": {"book": 81000, "recalculated": 90000}},
                  "total": 87000}
        if check(good, expect):
            ok = False
            print("FAIL the correct table was rejected:", check(good, expect)[:3])
        if not any("add up" in p for p in check(bad, expect)):
            ok = False
            print("FAIL a total that does not add up was not caught")
        missing = os.path.join(d, "missing.xlsx")
        wb = Workbook()
        wb.active.title = "قيد اليومية"
        wb.save(missing)
        if not check(missing, None):
            ok = False
            print("FAIL a workpaper with no depreciation test was not refused")
    print("check-depreciation: " + ("ok" if ok else "FAILED"))
    return 0 if ok else 1


if __name__ == "__main__":
    if "--selftest" in sys.argv[1:]:
        sys.exit(selftest())
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if not args:
        sys.exit("usage: check-depreciation.py WORKBOOK [--expect FIGURES.json] [--selftest]")
    figures = None
    if "--expect" in sys.argv:
        with open(sys.argv[sys.argv.index("--expect") + 1], encoding="utf-8") as fh:
            figures = json.load(fh)
    found = check(args[0], figures)
    for p in found:
        print("FAIL", p)
    print(f"check-depreciation: {args[0]}: " + ("ok" if not found else f"{len(found)} problems"))
    sys.exit(0 if not found else 1)
