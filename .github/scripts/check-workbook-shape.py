#!/usr/bin/env python3
"""Measure a reconciliation workbook against the properties Claude's reference workbook has.

Usage: check-workbook-shape.py WORKBOOK [--strict]

Where the properties come from: the reference workbook - the one a different assistant produced for
the same statement and ledger - read cell by cell and reported back as: sheet one 39 rows by 3
columns with six merged ranges A34:C34 through A39:C39, no frozen row, widths 58/20/70, and its
derived cells written as formulas rather than constants:

    =SUM('كشف البنك'!D2:D641)
    =ROUND(B8-B9,2)
    =ROUND('المطابقة اليومية'!G32,2)
    =ROUND(B13-B24,2)      with "يجب أن يكون صفراً" beside the last one

The other three sheets are 315x13, 641x9 and 32x10, frozen at A2, right to left.

Two kinds of property, kept apart on purpose:

  shape      - data-independent. Right to left, the frozen panes, the widths, a six-row block of
               three-column merges at the foot of sheet one, formulas for the derived cells, and the
               difference labelled. A workbook built from different numbers still has all of these,
               so a divergence here is a real one and `--strict` exits non-zero.
  data       - depends on the rows. Row and column counts, and where the merged block sits, follow
               the statement being reconciled, so these are printed for comparison and never fail:
               our fixtures are not the reference's month.

Why the formulas matter: a constant is a number somebody's arithmetic produced once. A formula is
one the reader can follow, and the reference workbook has four of them.
"""
import argparse
import sys

try:
    from openpyxl import load_workbook
except ImportError:
    sys.exit("openpyxl is needed: python -m pip install openpyxl")

SHEETS = ["التسوية البنكية", "دفتر الأستاذ", "كشف البنك", "المطابقة اليومية"]
REFERENCE_DIMS = {
    "التسوية البنكية": (39, 3),
    "دفتر الأستاذ": (315, 13),
    "كشف البنك": (641, 9),
    "المطابقة اليومية": (32, 10),
}
REFERENCE_WIDTHS = {"A": 58.0, "B": 20.0, "C": 70.0}
ZERO_LABEL = "يجب أن يكون صفراً"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("workbook")
    parser.add_argument("--strict", action="store_true",
                        help="exit non-zero when a shape property differs from the reference")
    args = parser.parse_args()

    book = load_workbook(args.workbook)          # formulas, not cached values
    values = load_workbook(args.workbook, data_only=True)
    shape, data, problems = [], [], []

    def note(bucket, ok, name, detail=""):
        bucket.append((ok, name, detail))
        if not ok and bucket is shape:
            problems.append(name)

    # --- sheets, direction, panes -------------------------------------------------------------
    note(shape, book.sheetnames == SHEETS, "four sheets, in the reference's order",
         str(book.sheetnames))
    for name in SHEETS:
        if name not in book.sheetnames:
            note(shape, False, f"{name} is present", "missing")
            continue
        sheet = book[name]
        note(shape, bool(sheet.sheet_view.rightToLeft), f"{name} is right to left", "")
        if name == SHEETS[0]:
            note(shape, sheet.freeze_panes is None, f"{name} has no frozen row",
                 str(sheet.freeze_panes))
        else:
            note(shape, str(sheet.freeze_panes) == "A2", f"{name} is frozen at A2",
                 str(sheet.freeze_panes))

    # --- sheet one's widths, merged block and formulas -----------------------------------------
    if SHEETS[0] in book.sheetnames:
        first = book[SHEETS[0]]
        widths = {k: (v.width or 0) for k, v in first.column_dimensions.items()}
        ok = all(abs(widths.get(col, 0) - width) < 0.51 for col, width in REFERENCE_WIDTHS.items())
        note(shape, ok, "column widths 58/20/70", str(widths))

        three_wide = [r for r in first.merged_cells.ranges if r.min_col == 1 and r.max_col == 3]
        note(shape, len(three_wide) == 6, "six three-column merged ranges at the foot",
             f"{len(three_wide)} found: {sorted(str(r) for r in three_wide)}")

        formulas = []
        for row in first.iter_rows():
            for cell in row:
                if isinstance(cell.value, str) and cell.value.startswith("="):
                    formulas.append((cell.coordinate, cell.value))
        has_sum = any(f.upper().startswith("=SUM(") and "!" in f for _, f in formulas)
        has_round = sum(1 for _, f in formulas if f.upper().startswith("=ROUND(")) >= 2
        note(shape, has_sum, "a cross-sheet SUM formula", str([f for _, f in formulas if "SUM" in f.upper()][:2]))
        note(shape, has_round, "at least two ROUND formulas for the derived balances",
             str([f for _, f in formulas if "ROUND" in f.upper()][:4]))
        labelled = any(
            isinstance(cell.value, str) and ZERO_LABEL in cell.value
            for row in values[SHEETS[0]].iter_rows() for cell in row
        )
        note(shape, labelled, "the difference row carries the zero label", ZERO_LABEL)

    # --- what depends on the data --------------------------------------------------------------
    for name in SHEETS:
        if name not in book.sheetnames:
            continue
        sheet = book[name]
        dims = (sheet.max_row, sheet.max_column)
        expected = REFERENCE_DIMS[name]
        note(data, dims == expected, f"{name} is {expected[0]}x{expected[1]} in the reference",
             f"ours is {dims[0]}x{dims[1]}")

    for bucket, title in ((shape, "shape (data-independent, must match)"),
                          (data, "data (follows the statement, printed only)")):
        print(f"\n== {title}")
        for ok, name, detail in bucket:
            mark = "PASS" if ok else ("DIFF" if bucket is shape else "n/a ")
            print(f"  {mark}  {name}" + (f"  [{detail}]" if detail else ""))

    if problems:
        print(f"\n{len(problems)} shape propert{'y' if len(problems) == 1 else 'ies'} differ from the reference:")
        for name in problems:
            print("  - " + name)
        return 1 if args.strict else 0
    print("\nevery shape property matches the reference workbook")
    return 0


if __name__ == "__main__":
    sys.exit(main())
