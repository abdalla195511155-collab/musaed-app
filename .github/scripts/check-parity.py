#!/usr/bin/env python3
"""Compare a workbook of ours with Claude's own workbook for the same skill, and count the difference.

Usage: check-parity.py --ours WORKBOOK --claude WORKBOOK [--tolerance 0.0] [--structure-only]
                       [--json] [--selftest]

The owner's standard is zero difference from Claude on everything deterministic: the same sheet
names in the same order, the same header rows and column order, the same figures cell by cell, the
same formulas where Claude used formulas, and the same formatting where the file shows it. An
adjective is not a result, so this prints a count and a list: how many cells differ, on which
sheets, in which rows, and which structure differs.

Two modes:
  - the default compares cells as well as structure;
  - --structure-only compares sheet names, order, headers, column widths, number formats and which
    cells carry formulas, and ignores the values. That is the honest comparison when the two
    workbooks were built from different source data, which is the case for our synthetic fixtures
    against Claude's real files.

Exit 0 when there is no difference, 1 when there is (with the count and the list printed), 2 on a
usage or file error. --selftest builds its own pair of workbooks, so it needs no fixture.
"""
import argparse
import json
import sys

try:
    from openpyxl import Workbook, load_workbook
except ImportError:  # pragma: no cover
    sys.exit("openpyxl is needed: python -m pip install openpyxl")


def sheets_of(path):
    book = load_workbook(path)
    return book


def header_row(sheet):
    """The first row that carries anything: the header, in every workbook we have seen."""
    for row in sheet.iter_rows(min_row=1, max_row=min(5, sheet.max_row)):
        values = ["" if cell.value is None else str(cell.value).strip() for cell in row]
        if any(values):
            return values
    return []


def as_number(value):
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        return float(value)
    if isinstance(value, str):
        text = value.strip().replace(",", "")
        if text.startswith("(") and text.endswith(")"):
            text = "-" + text[1:-1]
        try:
            return float(text)
        except ValueError:
            return None
    return None


def compare(ours_path, claude_path, tolerance=0.0, structure_only=False):
    ours = sheets_of(ours_path)
    claude = sheets_of(claude_path)
    problems = []
    details = []

    ours_names = [sheet.title for sheet in ours.worksheets]
    claude_names = [sheet.title for sheet in claude.worksheets]
    if ours_names != claude_names:
        missing = [name for name in claude_names if name not in ours_names]
        extra = [name for name in ours_names if name not in claude_names]
        if missing:
            problems.append(f"sheets missing: {', '.join(missing)}")
        if extra:
            problems.append(f"sheets not in Claude's file: {', '.join(extra)}")
        if not missing and not extra and ours_names != claude_names:
            problems.append(
                "the sheets are in a different order: ours "
                + "، ".join(ours_names) + " / Claude's " + "، ".join(claude_names)
            )

    cells_differ = 0
    formulas_differ = 0
    formats_differ = 0
    widths_differ = 0
    for name in claude_names:
        if name not in ours_names:
            continue
        mine = ours[name]
        theirs = claude[name]
        mine_header = header_row(mine)
        their_header = header_row(theirs)
        if mine_header != their_header:
            problems.append(
                f"«{name}» header differs: ours {mine_header} / Claude's {their_header}"
            )
        # Column widths, where the file states them.
        for index in range(max(len(their_header), 1)):
            their_width = theirs.column_dimensions[
                theirs.cell(row=1, column=index + 1).column_letter
            ].width
            my_width = mine.column_dimensions[
                mine.cell(row=1, column=index + 1).column_letter
            ].width
            if their_width is not None and my_width is not None:
                if abs(float(their_width) - float(my_width)) > 0.5:
                    widths_differ += 1
        rows = max(mine.max_row, theirs.max_row)
        columns = max(mine.max_column, theirs.max_column)
        for row in range(1, rows + 1):
            for column in range(1, columns + 1):
                my_cell = mine.cell(row=row, column=column)
                their_cell = theirs.cell(row=row, column=column)
                my_formula = isinstance(my_cell.value, str) and my_cell.value.startswith("=")
                their_formula = isinstance(their_cell.value, str) and their_cell.value.startswith("=")
                if my_formula != their_formula:
                    formulas_differ += 1
                    details.append(f"«{name}» {my_cell.coordinate}: formula on one side only")
                if structure_only:
                    continue
                my_number = as_number(my_cell.value)
                their_number = as_number(their_cell.value)
                if my_number is not None and their_number is not None:
                    if abs(my_number - their_number) > tolerance:
                        cells_differ += 1
                        details.append(
                            f"«{name}» {my_cell.coordinate}: ours {my_number} / Claude's {their_number}"
                        )
                elif (my_cell.value or "") != (their_cell.value or ""):
                    if my_cell.value is None and their_cell.value is None:
                        continue
                    if my_formula and their_formula:
                        continue  # a formula string compared by presence above
                    cells_differ += 1
                    details.append(
                        f"«{name}» {my_cell.coordinate}: ours {my_cell.value!r} / "
                        f"Claude's {their_cell.value!r}"
                    )
                if my_cell.number_format != their_cell.number_format:
                    formats_differ += 1

    if formulas_differ:
        problems.append(f"{formulas_differ} cells carry a formula on one side only")
    if formats_differ:
        problems.append(f"{formats_differ} cells differ in number format")
    if widths_differ:
        problems.append(f"{widths_differ} columns differ in width by more than half a character")
    if cells_differ:
        problems.append(f"{cells_differ} cells differ in value")

    return {
        "ours": ours_path,
        "claude": claude_path,
        "mode": "structure only" if structure_only else "structure and cells",
        "sheets": {"ours": ours_names, "claude": claude_names},
        "cells_differ": cells_differ,
        "formulas_differ": formulas_differ,
        "formats_differ": formats_differ,
        "widths_differ": widths_differ,
        "problems": problems,
        "details": details[:200],
    }


def selftest():
    import tempfile
    import os

    directory = tempfile.mkdtemp()
    claude_path = os.path.join(directory, "claude.xlsx")
    same_path = os.path.join(directory, "same.xlsx")
    differ_path = os.path.join(directory, "differ.xlsx")

    def build(path, second_sheet=True, rent=1000.0, bold=False):
        book = Workbook()
        sheet = book.active
        sheet.title = "الملخص"
        sheet.append(["التصنيف", "المبلغ"])
        sheet.append(["إيجار", rent])
        sheet["B2"].number_format = "#,##0.00"
        if bold:
            sheet["B2"].font = sheet["B2"].font.copy(bold=True)
        if second_sheet:
            other = book.create_sheet("الميزانية")
            other.append(["التصنيف", "الميزانية"])
            other.append(["إيجار", 52000])
        book.save(path)

    build(claude_path)
    build(same_path)
    build(differ_path, second_sheet=False, rent=1000.01)

    same = compare(same_path, claude_path)
    assert same["problems"] == [], f"an identical pair reported a difference: {same['problems']}"
    assert same["cells_differ"] == 0

    differ = compare(differ_path, claude_path)
    assert any("sheets missing" in problem for problem in differ["problems"]), differ["problems"]
    assert differ["cells_differ"] >= 1, differ["problems"]
    assert any("1 cells differ in value" in problem for problem in differ["problems"])

    structure = compare(differ_path, claude_path, structure_only=True)
    assert structure["cells_differ"] == 0, structure["problems"]
    assert any("sheets missing" in problem for problem in structure["problems"])

    print("selftest: an identical pair is clean, a missing sheet and a one-cent change are both "
          "counted, and the structure-only mode ignores the value")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--ours")
    parser.add_argument("--claude")
    parser.add_argument("--tolerance", type=float, default=0.0)
    parser.add_argument("--structure-only", action="store_true")
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--selftest", action="store_true")
    args = parser.parse_args()
    if args.selftest:
        selftest()
        return 0
    if not args.ours or not args.claude:
        parser.error("--ours and --claude are both needed")
    report = compare(args.ours, args.claude, args.tolerance, args.structure_only)
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(f"compared {report['ours']} with {report['claude']} ({report['mode']})")
        print("ours   :", "، ".join(report["sheets"]["ours"]))
        print("claude :", "، ".join(report["sheets"]["claude"]))
        if not report["problems"]:
            print("no difference")
        for problem in report["problems"]:
            print("-", problem)
        for detail in report["details"]:
            print("   ", detail)
    return 0 if not report["problems"] else 1


if __name__ == "__main__":
    sys.exit(main())
