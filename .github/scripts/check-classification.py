#!/usr/bin/env python3
"""Check that a reconciliation workpaper classified its unmatched items instead of counting them.

Usage: check-classification.py WORKBOOK [--selftest]

Claude's reconciliation does not stop at "how many did not match": each unmatched item is given a
type - a cheque in flight, a bank charge, a deposit in transit - because the type is what says what to
do about it. A count alone is a number the reader has to investigate from the beginning.

So the matching sheet has to carry a type column, and every row marked unmatched has to carry a type.
Exit 0 when it does, 1 with one line per failure otherwise.
"""
import sys

try:
    from openpyxl import Workbook, load_workbook
except ImportError:  # pragma: no cover
    sys.exit("openpyxl is needed: python -m pip install openpyxl")

MATCH_WORDS = ("المطابقة", "مطابقة", "matching", "unmatched")
UNMATCHED_WORDS = ("غير مطابق", "غير متطابق", "unmatched")
TYPE_WORDS = ("النوع", "نوع", "type", "التصنيف")


def text(value):
    return value if isinstance(value, str) else ("" if value is None else str(value))


def find_sheet(wb):
    for ws in wb.worksheets:
        if any(word in ws.title for word in MATCH_WORDS):
            return ws
    return None


def check(path):
    problems = []
    wb = load_workbook(path, data_only=True)
    ws = find_sheet(wb)
    if ws is None:
        return ["there is no matching sheet, so nothing is classified"]
    rows = [r for r in ws.iter_rows(values_only=True) if any(c not in (None, "") for c in r)]
    header_at = None
    type_col = None
    for i, r in enumerate(rows):
        for j, cell in enumerate(r):
            label = text(cell)
            if any(word in label for word in TYPE_WORDS) and header_at is None:
                header_at, type_col = i, j
        if header_at is not None:
            break
    if header_at is None:
        return [f"«{ws.title}» has no column that says what type an unmatched item is"]
    unmatched = 0
    untyped = []
    for r in rows[header_at + 1:]:
        line = " ".join(text(c) for c in r)
        if not any(word in line for word in UNMATCHED_WORDS):
            continue
        unmatched += 1
        value = r[type_col] if type_col < len(r) else None
        if not text(value).strip():
            untyped.append(text(r[0]) or "?")
    print(f"unmatched rows: {unmatched}, without a type: {len(untyped)}")
    if unmatched and untyped:
        problems.append(f"{len(untyped)} unmatched rows carry no type: {untyped[:5]}")
    return problems


def selftest():
    import os
    import tempfile

    def build(path, missing_type=False, no_type_column=False):
        wb = Workbook()
        ws = wb.active
        ws.title = "المطابقة اليومية"
        header = ["#", "البيان", "المبلغ", "الحالة"]
        if not no_type_column:
            header.append("النوع")
        ws.append(header)
        ws.append([1, "شيك رقم 12", 4500, "مطابق"] + ([""] if not no_type_column else []))
        ws.append([2, "شيك رقم 15", 3200, "غير مطابق"] +
                  (["" if missing_type else "شيك معلق"] if not no_type_column else []))
        ws.append([3, "رسوم بنكية", 35, "غير مطابق"] +
                  (["رسوم بنكية"] if not no_type_column else []))
        wb.save(path)

    ok = True
    with tempfile.TemporaryDirectory() as d:
        good = os.path.join(d, "good.xlsx")
        build(good)
        if check(good):
            ok = False
            print("FAIL the classified sheet was rejected:", check(good)[:2])
        for name, kwargs, needle in (
            ("untyped.xlsx", {"missing_type": True}, "carry no type"),
            ("nocolumn.xlsx", {"no_type_column": True}, "no column that says what type"),
        ):
            path = os.path.join(d, name)
            build(path, **kwargs)
            if not any(needle in p for p in check(path)):
                ok = False
                print(f"FAIL {name} was not caught")
    print("check-classification: " + ("ok" if ok else "FAILED"))
    return 0 if ok else 1


if __name__ == "__main__":
    if "--selftest" in sys.argv[1:]:
        sys.exit(selftest())
    if len(sys.argv) < 2:
        sys.exit("usage: check-classification.py WORKBOOK [--selftest]")
    found = check(sys.argv[1])
    for p in found:
        print("FAIL", p)
    print(f"check-classification: {sys.argv[1]}: " + ("ok" if not found else f"{len(found)} problems"))
    sys.exit(0 if not found else 1)
