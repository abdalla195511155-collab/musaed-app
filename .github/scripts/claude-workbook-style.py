#!/usr/bin/env python3
"""Regenerate the workbook style spec from the reference workbook.

Usage: claude-workbook-style.py REFERENCE.xlsx [OUT]

Where the numbers come from: the reference is the reconciliation workbook produced by a different
assistant for the same statement and ledger. Every value written here was read out of it cell by
cell - column widths and row heights, font name/size/bold/colour, fill, number format, alignment
and wrap, merged ranges, freeze panes, and sheet_view.rightToLeft - per sheet.

The reference workbook is NOT in this repository and must not be. It is a real bank statement: the
account number, the bank, the amounts and the descriptions are the account holder's own documents,
and keeping them out of the tree is the whole reason the fixture generator exists. So this script
lives here and the file it reads does not: run it against a copy of the reference held outside the
repository when the spec needs regenerating, and commit only the spec it prints.

What that means for the test that reads the spec: it catches a workbook drifting away from what was
encoded here. It cannot catch a property of the reference that nobody encoded, because the test
never sees the reference. That limitation is real and is stated in the test's own comment.
"""
import json
import sys

try:
    import openpyxl
except ImportError:
    sys.exit("openpyxl is needed: python -m pip install openpyxl")


def text(value):
    return None if value is None else str(value)


def spec(path):
    book = openpyxl.load_workbook(path)
    out = {
        "_provenance": (
            "Read cell by cell out of the reference reconciliation workbook, which is not in this "
            "repository: it holds the account holder's own statement. Regenerate with "
            ".github/scripts/claude-workbook-style.py against a copy held outside the repository. "
            "It records presentation only - no cell values - and it is what the workbook test holds "
            "the generated file to."
        )
    }
    for sheet in book.worksheets:
        page = {
            "dims": [sheet.max_row, sheet.max_column],
            "freeze": text(sheet.freeze_panes),
            "right_to_left": bool(sheet.sheet_view.rightToLeft),
            "autofilter": text(sheet.auto_filter.ref),
            "widths": {k: [v.width, v.hidden] for k, v in sheet.column_dimensions.items()},
            "merges": [str(r) for r in sheet.merged_cells.ranges],
            "row_heights": {k: v.height for k, v in sheet.row_dimensions.items() if v.height},
            "styles": [],
        }
        seen = set()
        for row in sheet.iter_rows(min_row=1, max_row=min(sheet.max_row, 60)):
            for cell in row:
                font = cell.font
                fill = cell.fill
                align = cell.alignment
                key = (
                    font.name, font.sz, font.b, text(font.color.rgb) if font.color else None,
                    text(fill.fgColor.rgb) if fill is not None and fill.fill_type else None,
                    cell.number_format, align.horizontal, align.vertical, align.wrap_text,
                    text(cell.border.left.style),
                )
                if key in seen:
                    continue
                seen.add(key)
                page["styles"].append({
                    "at": cell.coordinate,
                    "font": [font.name, font.sz, font.b, text(font.color.rgb) if font.color else None],
                    "fill": text(fill.fgColor.rgb) if fill is not None and fill.fill_type else None,
                    "number_format": cell.number_format,
                    "align": [align.horizontal, align.vertical, align.wrap_text],
                    "border": [text(cell.border.left.style), text(cell.border.top.style)],
                })
        out[sheet.title] = page
    return out


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    result = spec(sys.argv[1])
    body = json.dumps(result, ensure_ascii=False, indent=1)
    if len(sys.argv) > 2:
        with open(sys.argv[2], "w", encoding="utf-8") as handle:
            handle.write(body + "\n")
        print("wrote " + sys.argv[2])
    else:
        print(body)


if __name__ == "__main__":
    main()
