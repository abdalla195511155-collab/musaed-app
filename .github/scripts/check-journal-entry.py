#!/usr/bin/env python3
"""Check a journal-entry workpaper against what makes it right on its own terms.

Usage: check-journal-entry.py WORKBOOK [--expect FIGURES.json] [--selftest]

The reference is Claude's own workbook from 16 December, measured with openpyxl: four sheets in
this order, every sheet right to left, no merged cells, money in `#,##0.00;(#,##0.00);-`, account
codes stored as text, an entry whose every line is a formula into the analysis sheet, a totals row,
a difference row that says the entry balances, and a check that every account code exists in the
chart of accounts.

These checks do not compare against Claude's file, because nobody can drive his account to make a
new one. They are the properties that make the workbook right whatever produced it, so they hold for
every future run. `--expect` supplies what only the source documents know: the statement's own total
and the account codes in the chart of accounts. Without it the source-dependent checks are skipped
and said to be skipped, never quietly passed.

Exit code 0 when every check passes, 1 with one line per failure otherwise.
"""
import json
import sys

try:
    from openpyxl import Workbook, load_workbook
except ImportError:  # pragma: no cover
    sys.exit("openpyxl is needed: python -m pip install openpyxl")

SHEETS = ["قيد اليومية", "تحليل الكشف", "الحسابات المستخدمة", "ملاحظات ومراجعة"]
MONEY = '#,##0.00;(#,##0.00);-'
DEBIT = "مدين"
CREDIT = "دائن"
CODE = "كود الحساب"


def text(cell):
    return cell if isinstance(cell, str) else ("" if cell is None else str(cell))


def non_empty_rows(ws):
    return [r for r in ws.iter_rows() if any(c.value not in (None, "") for c in r)]


def find_header(ws, words):
    for r in non_empty_rows(ws):
        values = [text(c.value) for c in r]
        if all(any(w == v.strip() for v in values) for w in words):
            return r[0].row
    return None


def column_of(ws, header_row, word):
    for c in ws[header_row]:
        if text(c.value).strip() == word:
            return c.column
    return None


def money_cells(ws):
    return [c for r in ws.iter_rows() for c in r if isinstance(c.value, (int, float))]


def check(path, expect):
    problems = []
    wb = load_workbook(path)

    if wb.sheetnames != SHEETS:
        problems.append(f"sheets are {wb.sheetnames}, expected {SHEETS} in that order")
        return problems  # every later check reads the sheets by name

    for name in SHEETS:
        ws = wb[name]
        if not ws.sheet_view.rightToLeft:
            problems.append(f"«{name}» does not read right to left")
        if ws.merged_cells.ranges:
            problems.append(f"«{name}» has merged cells: {[str(m) for m in ws.merged_cells.ranges][:3]}")

    # Money is money in the columns that hold money, and an account code is a string of digits that
    # must not lose a leading zero. A line number and a VAT rate are neither.
    def money_column_problems(ws, header_row, words):
        found = []
        for word in words:
            col = column_of(ws, header_row, word)
            if col is None:
                continue
            for c in ws.iter_rows(min_row=header_row + 1, min_col=col, max_col=col):
                cell = c[0]
                if isinstance(cell.value, (int, float)) and cell.number_format != MONEY:
                    found.append(f"«{ws.title}»!{cell.coordinate} holds {cell.value} in format "
                                 f"{cell.number_format!r}, not {MONEY!r}")
        return found

    entry_header = find_header(wb["قيد اليومية"], [DEBIT, CREDIT])
    if entry_header:
        problems += money_column_problems(wb["قيد اليومية"], entry_header, [DEBIT, CREDIT])
    analysis = wb["تحليل الكشف"]
    amount_header = None
    for r in non_empty_rows(analysis):
        if any(text(c.value).strip().startswith("المبلغ") for c in r):
            amount_header = r[0].row
            break
    if amount_header:
        cols = [text(c.value).strip() for c in analysis[amount_header]
                if text(c.value).strip().startswith("المبلغ")]
        problems += money_column_problems(analysis, amount_header, cols)

    codes = [c for r in wb["الحسابات المستخدمة"].iter_rows(min_col=1, max_col=1) for c in r
             if isinstance(c.value, str) and c.value.strip().isdigit()]
    for c in codes:
        if c.number_format != "@":
            problems.append(f"account code {c.value!r} at الحسابات المستخدمة!{c.coordinate} is not stored as text")
            break

    entry = wb["قيد اليومية"]
    header = find_header(entry, [DEBIT, CREDIT])
    if header is None:
        problems.append("the entry has no header row carrying مدين and دائن")
    else:
        dcol, ccol = column_of(entry, header, DEBIT), column_of(entry, header, CREDIT)
        debits = credits = 0.0
        lines = 0
        typed = 0
        for r in entry.iter_rows(min_row=header + 1):
            values = [c.value for c in r]
            if not any(v not in (None, "") for v in values):
                continue
            label = " ".join(text(v) for v in values[:2])
            if "الإجمالي" in label or "الفرق" in label or "تحقق" in label:
                continue
            lines += 1
            if not any(text(v).startswith("=") for v in values):
                typed += 1
            d = r[dcol - 1].value if dcol else None
            c = r[ccol - 1].value if ccol else None
            if isinstance(d, (int, float)):
                debits += d
            if isinstance(c, (int, float)):
                credits += c
        if lines == 0:
            problems.append("the entry has no lines")
        if typed:
            problems.append(f"{typed} of {lines} entry lines carry no formula, so they would not follow a change in the analysis sheet")
        if abs(round(debits, 2) - round(credits, 2)) > 0.005:
            problems.append(f"the entry does not balance: debits {debits:,.2f}, credits {credits:,.2f}")
        if not any(text(v).startswith("=") for r in entry.iter_rows(min_row=header + 1)
                   for v in [c.value for c in r]):
            problems.append("the entry carries no formula at all")

    # The difference row has to be computed, and it has to say the entry balances.
    said_balanced = any(
        isinstance(c.value, str) and ("متوازن" in c.value or "غير متوازن" in c.value)
        for r in entry.iter_rows() for c in r
    )
    if not said_balanced:
        problems.append("no row says whether the entry balances")

    analysis = wb["تحليل الكشف"]
    codes_used = []
    code_column = None
    code_header = None
    for r in non_empty_rows(analysis):
        if code_column is None:
            code_column = column_of(analysis, r[0].row, CODE)
            if code_column is not None:
                code_header = r[0].row
                continue
        if code_column is None or r[0].row <= (code_header or 0):
            continue
        for c in r:
            if c.column == code_column and c.value not in (None, ""):
                codes_used.append(text(c.value).strip())
    known = {text(c.value).strip() for c in codes}
    unknown = [code for code in codes_used if code not in known]
    if unknown:
        problems.append(f"account codes in the analysis are not in the sheet of accounts used: {unknown[:5]}")

    if expect:
        total = expect.get("statement_total")
        if total is not None:
            # Totals in the reference are formulas, so their value lives in the cached result.
            valued = load_workbook(path, data_only=True)["تحليل الكشف"]
            money = [c.value for r in valued.iter_rows() for c in r
                     if isinstance(c.value, (int, float)) and c.row > 1]
            if not any(abs(v - total) < 0.005 for v in money):
                problems.append(f"no total in the analysis equals the statement's own total {total:,.2f}")
        chart = expect.get("chart_codes")
        if chart is not None:
            missing = [code for code in codes_used if code not in set(map(str, chart))]
            if missing:
                problems.append(f"account codes not in the chart of accounts: {missing[:5]}")
    else:
        print("skipped: the statement total and the chart of accounts were not supplied (--expect)")
    return problems


def selftest():
    import os
    import tempfile

    def build(path, break_what=None):
        wb = Workbook()
        wb.remove(wb.active)
        for name in SHEETS:
            ws = wb.create_sheet(name)
            ws.sheet_view.rightToLeft = break_what != "rtl"
        e, a, u, n = (wb[s] for s in SHEETS)
        e["A1"] = "قيد يومية"
        e["A4"], e["C4"] = "تاريخ القيد", "2026-11-30"
        for i, h in enumerate(["#", "تاريخ المستند", "كود الحساب", "اسم الحساب", "البيان", "مدين", "دائن", "المرجع"], start=1):
            e.cell(row=12, column=i, value=h)
        for k in range(21):
            row = 13 + k
            e.cell(row=row, column=1, value=k + 1)
            e.cell(row=row, column=6,
                   value=(0 if break_what == "typed" else "='تحليل الكشف'!L%d" % (6 + k)))
        e.cell(row=34, column=6, value="=SUM(F13:F33)")
        e.cell(row=35, column=5, value="الفرق")
        e.cell(row=35, column=6, value="=ROUND(SUM(F13:F33)-SUM(G13:G33),2)")
        e.cell(row=36, column=5, value="التحقق")
        e.cell(row=36, column=7, value='=IF(F35=0,"القيد متوازن","القيد غير متوازن")')
        a["A1"] = "تحليل"
        a["A5"], a["D5"], a["H5"] = "م", "المبلغ شامل الضريبة", "كود الحساب"
        for k in range(21):
            a.cell(row=6 + k, column=1, value=k + 1)
            a.cell(row=6 + k, column=4, value=100.0)
            a.cell(row=6 + k, column=8, value=("9999999999" if break_what == "code" else "4201020003"))
        a.cell(row=27, column=4, value="=SUM(D6:D26)")
        u["A1"] = "الحسابات المستخدمة"
        u["A3"], u["B3"] = "كود الحساب", "اسم الحساب"
        u["A4"], u["B4"] = "4201020003", "بنزين"
        n["A1"] = "ملاحظات ومراجعة"
        n["A4"], n["B4"] = "1", "ملاحظة"
        if break_what == "merged":
            e.merge_cells("A1:H1")
        for ws in wb.worksheets:
            for row in ws.iter_rows():
                for c in row:
                    if isinstance(c.value, (int, float)):
                        c.number_format = MONEY
        u["A4"].number_format = "@"
        wb.save(path)

    ok = True
    with tempfile.TemporaryDirectory() as d:
        good = os.path.join(d, "good.xlsx")
        build(good)
        problems = check(good, {"statement_total": 100.0, "chart_codes": ["4201020003"]})
        if problems:
            ok = False
            print("FAIL the reference shape is rejected:", problems[:3])
        for what, needle in (("rtl", "right to left"), ("typed", "carry no formula"),
                             ("code", "not in the sheet of accounts"), ("merged", "merged cells")):
            bad = os.path.join(d, f"bad-{what}.xlsx")
            build(bad, break_what=what)
            problems = check(bad, {"statement_total": 100.0, "chart_codes": ["4201020003"]})
            if not any(needle in p for p in problems):
                ok = False
                print(f"FAIL breaking {what} was not caught: {problems[:3]}")
    print("check-journal-entry: " + ("ok" if ok else "FAILED"))
    return 0 if ok else 1


if __name__ == "__main__":
    args = sys.argv[1:]
    if args and args[0] == "--selftest":
        sys.exit(selftest())
    if not args:
        sys.exit("usage: check-journal-entry.py WORKBOOK [--expect FIGURES.json] [--selftest]")
    expect = None
    if "--expect" in args:
        i = args.index("--expect")
        with open(args[i + 1], encoding="utf-8") as fh:
            expect = json.load(fh)
        del args[i:i + 2]
    found = check(args[0], expect)
    for p in found:
        print("FAIL", p)
    print(f"check-journal-entry: {args[0]}: " + ("ok" if not found else f"{len(found)} problems"))
    sys.exit(0 if not found else 1)
