#!/usr/bin/env python3
"""Check that a variance-analysis workpaper decomposed the gap three ways, and that it adds up.

Usage: check-variance.py WORKBOOK [--expect FIGURES.json] [--selftest]

Claude decomposed the variance into volume, mix and price. Our run merged volume and mix into one
driver: the total reconciled, so nothing looked wrong, but the mix drag disappeared from the answer -
the one number that says which products moved the margin. A two-way split is not a smaller answer to
the same question, it is an answer to a different one.

So the workpaper has to carry the three drivers as separate lines, each with its contribution, and
the three have to add up to the total variance it states. This script checks that arithmetic and, with
--expect, the total against the figure the source produces.

Exit 0 when the three drivers are there and add up, 1 with one line per failure otherwise.
"""
import json
import os
import sys

try:
    from openpyxl import Workbook, load_workbook
except ImportError:  # pragma: no cover
    sys.exit("openpyxl is needed: python -m pip install openpyxl")

DRIVERS = {
    "volume": ("الحجم", "volume", "الكمية"),
    "mix": ("المزيج", "mix", "التشكيلة"),
    "price": ("السعر", "price", "الأسعار"),
}


def text(value):
    return value if isinstance(value, str) else ("" if value is None else str(value))


def rows_of(ws):
    return [r for r in ws.iter_rows(values_only=True) if any(c not in (None, "") for c in r)]


def find_sheet(wb):
    for ws in wb.worksheets:
        if any(word in ws.title for word in ("تباين", "variance", "تحليل")):
            return ws
    return wb.worksheets[0] if wb.worksheets else None


def check(path, expect):
    problems = []
    ws = find_sheet(load_workbook(path, data_only=True))
    if ws is None:
        return ["the workbook has no sheet at all"]
    rows = rows_of(ws)
    found = {}
    stated_total = None
    for r in rows:
        label = " ".join(text(c) for c in r[:2]).lower()
        amount = next((c for c in reversed(r) if isinstance(c, (int, float))), None)
        # A row counts for a driver only when it names that driver and no other: «أثر الحجم
        # والمزيج» is the merged line this check exists to catch, not two drivers.
        named = [name for name, words in DRIVERS.items() if any(w.lower() in label for w in words)]
        if len(named) == 1 and amount is not None and named[0] not in found:
            found[named[0]] = amount
        if ("الإجمالي" in label or "total" in label) and amount is not None:
            stated_total = amount
    for name in DRIVERS:
        if name not in found:
            problems.append(f"the {name} driver is not a line of its own: a two-way split loses the "
                            f"drag that says which products moved the margin")
    if stated_total is None:
        problems.append("the analysis states no total variance")
    elif len(found) == 3:
        total = round(sum(found.values()), 2)
        print(f"drivers: {found}, sum {total:,.2f}, stated total {stated_total:,.2f}")
        if abs(total - stated_total) > 0.01:
            problems.append(f"the three drivers add up to {total:,.2f}, but the total is "
                            f"{stated_total:,.2f}")
    if expect and expect.get("total") is not None and stated_total is not None:
        if abs(stated_total - expect["total"]) > 0.01:
            problems.append(f"the total variance is {stated_total:,.2f}, expected {expect['total']:,.2f}")
    return problems


def selftest():
    import tempfile

    def build(path, merge_mix=False, wrong_total=False):
        wb = Workbook()
        ws = wb.active
        ws.title = "تحليل التباين"
        ws.append(["البند", "الأثر"])
        ws.append(["أثر الحجم (volume)", 12000])
        if merge_mix:
            ws.append(["أثر الحجم والمزيج", -4000])
        else:
            ws.append(["أثر المزيج (mix)", -9000])
            ws.append(["أثر السعر (price)", 3000])
        ws.append(["الإجمالي", 6001 if wrong_total else 6000])
        wb.save(path)

    ok = True
    with tempfile.TemporaryDirectory() as d:
        good, merged, wrong = (os.path.join(d, n) for n in ("good.xlsx", "merged.xlsx", "wrong.xlsx"))
        build(good)
        build(merged, merge_mix=True)
        build(wrong, wrong_total=True)
        if check(good, {"total": 6000}):
            ok = False
            print("FAIL the three-way analysis was rejected:", check(good, {"total": 6000})[:3])
        if not any("mix driver" in p for p in check(merged, None)):
            ok = False
            print("FAIL a two-way split was not caught")
        if not any("add up" in p for p in check(wrong, None)):
            ok = False
            print("FAIL a total that does not add up was not caught")
    print("check-variance: " + ("ok" if ok else "FAILED"))
    return 0 if ok else 1


if __name__ == "__main__":
    if "--selftest" in sys.argv[1:]:
        sys.exit(selftest())
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if not args:
        sys.exit("usage: check-variance.py WORKBOOK [--expect FIGURES.json] [--selftest]")
    figures = None
    if "--expect" in sys.argv:
        with open(sys.argv[sys.argv.index("--expect") + 1], encoding="utf-8") as fh:
            figures = json.load(fh)
    found = check(args[0], figures)
    for p in found:
        print("FAIL", p)
    print(f"check-variance: {args[0]}: " + ("ok" if not found else f"{len(found)} problems"))
    sys.exit(0 if not found else 1)
