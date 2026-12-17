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


def is_blank(value):
    return value is None or (isinstance(value, str) and value.strip() == "")


def is_number(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def formula_text(value):
    if isinstance(value, str) and value.strip().startswith("="):
        return " ".join(value.split())
    return None


def cached_value(path):
    """The workbook as Excel last calculated it: a formula's result, not its text."""
    return load_workbook(path, data_only=True)


def compare(ours_path, claude_path, tolerance=0.0, structure_only=False):
    ours = sheets_of(ours_path)
    claude = sheets_of(claude_path)
    # A formula's text is not its result: compare both, from the same files.
    ours_values = cached_value(ours_path)
    claude_values = cached_value(claude_path)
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
        if not missing and not extra:
            problems.append(
                "the sheets are in a different order: ours "
                + "، ".join(ours_names) + " / Claude's " + "، ".join(claude_names)
            )

    cells_differ = 0
    formulas_differ = 0
    unverified = 0
    formats_differ = 0
    styles_differ = 0
    widths_differ = 0
    for name in claude_names:
        if name not in ours_names:
            continue
        mine = ours[name]
        theirs = claude[name]
        mine_cached = ours_values[name]
        theirs_cached = claude_values[name]
        mine_header = header_row(mine)
        their_header = header_row(theirs)
        if mine_header != their_header:
            problems.append(
                f"«{name}» header differs: ours {mine_header} / Claude's {their_header}"
            )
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
                my_formula = formula_text(my_cell.value)
                their_formula = formula_text(their_cell.value)
                where = f"«{name}» {my_cell.coordinate}"

                # Format is structure, not data: it is compared in both modes.
                if my_cell.number_format != their_cell.number_format:
                    formats_differ += 1
                    if formats_differ <= 20:
                        details.append(
                            f"{where}: number format {my_cell.number_format!r} / "
                            f"{their_cell.number_format!r}"
                        )
                # Bold is how a total reads as a total at a glance, so it is part of the shape.
                my_bold = bool(my_cell.font and my_cell.font.bold)
                their_bold = bool(their_cell.font and their_cell.font.bold)
                if my_bold != their_bold:
                    styles_differ += 1
                    if styles_differ <= 20:
                        details.append(
                            f"{where}: bold {my_bold} / Claude's {their_bold}"
                        )

                if my_formula and their_formula:
                    # Both are formulas: the text has to be the same formula, and the result has
                    # to be the same number. Two different formulas that happen to agree today are
                    # not the same workbook, and one that agrees on the same formula is.
                    if my_formula != their_formula:
                        formulas_differ += 1
                        details.append(
                            f"{where}: formula {my_formula} / Claude's {their_formula}"
                        )
                    my_result = as_number(mine_cached.cell(row=row, column=column).value)
                    their_result = as_number(theirs_cached.cell(row=row, column=column).value)
                    if my_result is not None and their_result is not None:
                        if abs(my_result - their_result) > tolerance:
                            cells_differ += 1
                            details.append(
                                f"{where}: result {my_result} / Claude's {their_result}"
                            )
                    elif structure_only:
                        continue
                    elif my_result is None and their_result is None:
                        # Neither file stores a calculated result - Claude's own workbooks do not,
                        # they are written by a tool that leaves the cache empty - so the formula
                        # text compared above is the whole comparison, and it matched.
                        continue
                    elif my_result is None or their_result is None:
                        unverified += 1
                    continue

                if my_formula or their_formula:
                    # A formula on one side and a typed value on the other is a difference in how
                    # the workbook is built. Where the formula side has a cached result, the two
                    # values are compared as well, so "same number, pasted instead of calculated"
                    # is reported as the difference it is.
                    formulas_differ += 1
                    details.append(
                        f"{where}: formula on one side only "
                        f"(ours {my_formula or my_cell.value!r} / Claude's {their_formula or their_cell.value!r})"
                    )
                    my_number = as_number(
                        mine_cached.cell(row=row, column=column).value if my_formula else my_cell.value
                    )
                    their_number = as_number(
                        theirs_cached.cell(row=row, column=column).value
                        if their_formula else their_cell.value
                    )
                    if my_number is not None and their_number is not None:
                        if abs(my_number - their_number) > tolerance:
                            cells_differ += 1
                            details.append(
                                f"{where}: value {my_number} / Claude's {their_number}"
                            )
                    continue

                if structure_only:
                    continue
                my_blank = is_blank(my_cell.value)
                their_blank = is_blank(their_cell.value)
                if my_blank != their_blank:
                    # A zero and an empty cell are not the same cell: one says "nothing here" and
                    # the other says "zero", and a reader acts differently on each.
                    cells_differ += 1
                    details.append(
                        f"{where}: ours {my_cell.value!r} / Claude's {their_cell.value!r} "
                        "(one side is blank)"
                    )
                    continue
                if my_blank and their_blank:
                    continue
                my_number = as_number(my_cell.value)
                their_number = as_number(their_cell.value)
                my_numeric = is_number(my_cell.value)
                their_numeric = is_number(their_cell.value)
                if my_numeric != their_numeric:
                    # The same figure stored one way as a number and the other as text: Excel does
                    # not add a text figure up, so this is the defect that hides in plain sight.
                    cells_differ += 1
                    details.append(
                        f"{where}: ours {my_cell.value!r} / Claude's {their_cell.value!r} "
                        "(a figure stored as text on one side)"
                    )
                    continue
                if my_number is not None and their_number is not None:
                    if abs(my_number - their_number) > tolerance:
                        cells_differ += 1
                        details.append(f"{where}: ours {my_number} / Claude's {their_number}")
                elif my_cell.value != their_cell.value:
                    cells_differ += 1
                    details.append(
                        f"{where}: ours {my_cell.value!r} / Claude's {their_cell.value!r}"
                    )

    if formulas_differ:
        problems.append(f"{formulas_differ} cells differ in formula or in having one at all")
    if formats_differ:
        problems.append(f"{formats_differ} cells differ in number format")
    if styles_differ:
        problems.append(f"{styles_differ} cells differ in bold")
    if widths_differ:
        problems.append(f"{widths_differ} columns differ in width by more than half a character")
    if cells_differ:
        problems.append(f"{cells_differ} cells differ in value")
    if unverified:
        problems.append(
            f"{unverified} cells could not be compared: one side has a formula with no cached "
            "result, so there is no number to check it against"
        )

    return {
        "ours": ours_path,
        "claude": claude_path,
        "mode": "structure only" if structure_only else "structure and cells",
        "sheets": {"ours": ours_names, "claude": claude_names},
        "cells_differ": cells_differ,
        "formulas_differ": formulas_differ,
        "formats_differ": formats_differ,
        "styles_differ": styles_differ,
        "widths_differ": widths_differ,
        "unverified": unverified,
        "problems": problems,
        "details": details[:200],
    }


def selftest():
    import os
    import tempfile

    directory = tempfile.mkdtemp()
    claude_path = os.path.join(directory, "claude.xlsx")
    same_path = os.path.join(directory, "same.xlsx")
    differ_path = os.path.join(directory, "differ.xlsx")
    formula_path = os.path.join(directory, "formula.xlsx")
    format_path = os.path.join(directory, "format.xlsx")

    def build(path, second_sheet=True, rent=1000.0, formula=None, number_format="#,##0.00"):
        book = Workbook()
        sheet = book.active
        sheet.title = "الملخص"
        sheet.append(["التصنيف", "المبلغ"])
        sheet.append(["إيجار", formula if formula else rent])  # None writes a blank cell
        sheet["B2"].number_format = number_format
        if second_sheet:
            other = book.create_sheet("الميزانية")
            other.append(["التصنيف", "الميزانية"])
            other.append(["إيجار", 52000])
        book.save(path)

    build(claude_path)
    build(same_path)
    build(differ_path, second_sheet=False, rent=1000.01)
    build(formula_path, formula="=52000*2")
    build(format_path, number_format="0")

    same = compare(same_path, claude_path)
    assert same["problems"] == [], f"an identical pair reported a difference: {same['problems']}"
    assert same["cells_differ"] == 0

    differ = compare(differ_path, claude_path)
    assert any("sheets missing" in problem for problem in differ["problems"]), differ["problems"]
    assert differ["cells_differ"] >= 1, differ["problems"]
    assert any("cells differ in value" in problem for problem in differ["problems"])

    structure = compare(differ_path, claude_path, structure_only=True)
    assert structure["cells_differ"] == 0, structure["problems"]
    assert any("sheets missing" in problem for problem in structure["problems"])

    # A formula where Claude typed a value is a difference, even when the number is the same.
    formula = compare(formula_path, claude_path)
    assert formula["formulas_differ"] >= 1, formula["problems"]
    assert any("formula on one side only" in detail for detail in formula["details"]), formula["details"]

    # The right value in the wrong number format is a difference in structure-only mode too.
    formatted = compare(format_path, claude_path, structure_only=True)
    assert formatted["formats_differ"] >= 1, formatted["problems"]
    assert any("number format" in problem for problem in formatted["problems"]), formatted["problems"]
    assert formatted["cells_differ"] == 0, formatted["problems"]

    # Two different formulas on the same cell are not the same workbook, whatever they evaluate to.
    other_formula = os.path.join(directory, "other-formula.xlsx")
    build(other_formula, formula="=104000")
    two_formulas = compare(other_formula, formula_path)
    assert two_formulas["formulas_differ"] >= 1, two_formulas["problems"]
    assert any("formula =104000" in detail for detail in two_formulas["details"]), two_formulas["details"]

    # A figure stored as text on one side is a difference even when it reads the same.
    text_number = os.path.join(directory, "text-number.xlsx")
    build(text_number, rent="1000")
    as_text = compare(text_number, claude_path)
    assert as_text["cells_differ"] >= 1, as_text["problems"]
    assert any("figure stored as text" in detail for detail in as_text["details"]), as_text["details"]

    # A zero is not a blank.
    zero_path = os.path.join(directory, "zero.xlsx")
    blank_path = os.path.join(directory, "blank.xlsx")
    build(zero_path, rent=0)
    build(blank_path, rent=None)
    zero_vs_blank = compare(zero_path, blank_path)
    assert zero_vs_blank["cells_differ"] >= 1, zero_vs_blank["problems"]
    assert any("one side is blank" in detail for detail in zero_vs_blank["details"]), zero_vs_blank["details"]

    # Bold on a total is part of the shape.
    bold_path = os.path.join(directory, "bold.xlsx")
    build(bold_path)
    from openpyxl.styles import Font
    bold_book = load_workbook(bold_path)
    bold_book["الملخص"]["B2"].font = Font(bold=True)
    bold_book.save(bold_path)
    bold = compare(bold_path, claude_path, structure_only=True)
    assert bold["styles_differ"] >= 1, bold["problems"]
    assert any("differ in bold" in problem for problem in bold["problems"]), bold["problems"]

    print("selftest: identical is clean; a missing sheet and a one-cent change are counted; a formula "
          "where Claude typed a value is counted; two different formulas are counted; a wrong number "
          "format is counted in structure-only mode; a figure stored as text is counted; a zero "
          "against a blank is counted; bold against no bold is counted; structure-only ignores the "
          "values")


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
