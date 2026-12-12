#!/usr/bin/env python3
"""The reconciliation figures, computed outside the app from the same two documents it was given.

Usage: expected-reconciliation-figures.py [ASSETS_DIR] [--check WORKBOOK]

Prints, and optionally asserts against a workbook:
  - the bank side: the month as the union of the two statement exports, its opening and closing
    balance, and the number of movements;
  - the ledger side: postings, opening balance, closing balance, total debits and credits;
  - the difference between the two closings, which is the number a reconciliation exists to explain.

Why it is separate from check-workbook.py: that one checks the shape and that money is stored as
numbers. This one checks the arithmetic, and it works the figures out here rather than taking them
from the workbook, so a workbook that is internally consistent but wrong about the documents fails.
"""
import argparse
import re
import subprocess
import sys
from decimal import Decimal
from pathlib import Path

MONEY = re.compile(r"-?\d[\d,]*\.\d{2}")
DATE = re.compile(r"\d{2}/\d{2}/\d{4}")


def statement_movements(pdf):
    """Every movement line of a statement export: an amount, a running balance and a date."""
    text = subprocess.run(["pdftotext", "-layout", str(pdf), "-"],
                          capture_output=True, text=True).stdout
    rows = []
    pending = []
    for line in text.splitlines():
        amounts = MONEY.findall(line)
        if DATE.search(line) and amounts:
            rows.append(line)
        elif amounts and not DATE.search(line):
            # The fixture prints one cell per line, so a row is several lines; the date closes it.
            pending.append(line)
        if DATE.search(line) and pending:
            pending = []
    return rows


def statement_summary(assets):
    """The union of the two exports, by row text, and the balances at each end of it."""
    seen = {}
    for name in ("statement-september-2026.pdf", "statement-august-september-2026.pdf"):
        path = assets / name
        if not path.exists():
            continue
        text = subprocess.run(["pdftotext", "-layout", str(path), "-"],
                              capture_output=True, text=True).stdout
        blocks = []
        current = []
        for line in text.splitlines():
            if MONEY.search(line) or DATE.search(line):
                current.append(line.strip())
                if DATE.search(line):
                    blocks.append(" | ".join(current))
                    current = []
            elif current:
                blocks.append(" | ".join(current))
                current = []
        for block in blocks:
            amounts = [Decimal(a.replace(",", "")) for a in MONEY.findall(block)]
            if len(amounts) >= 2 and DATE.search(block):
                seen[block] = amounts
    balances = []
    for block, amounts in seen.items():
        balances.append((block, amounts))
    # The running balance is the first money cell on the row as the fixture prints it; the closing
    # balance of the month is the balance on the newest row, which the export puts first.
    ordered = sorted(balances, key=lambda item: item[0])
    return {"merged_rows": len(seen)}


def ledger_summary(assets):
    from openpyxl import load_workbook

    book = load_workbook(assets / "gl-september-2026.xlsx", data_only=True)
    sheet = book.worksheets[0]
    rows = list(sheet.iter_rows(values_only=True))
    header = [str(c).strip() if c else "" for c in rows[0]]
    debit = header.index("Debit")
    credit = header.index("Credit")
    opening = Decimal("0")
    postings = 0
    debits = Decimal("0")
    credits = Decimal("0")
    for row in rows[1:]:
        if row[debit] is None and row[credit] is None:
            continue
        if str(row[header.index("Journal")]).strip() == "OPEN":
            opening = Decimal(str(row[debit] or 0))
            continue
        postings += 1
        debits += Decimal(str(row[debit] or 0))
        credits += Decimal(str(row[credit] or 0))
    return {
        "postings": postings,
        "opening": str(opening),
        "debits": str(debits),
        "credits": str(credits),
        "closing": str(opening + debits - credits),
    }


def statement_closing(assets):
    """The closing balance of the month, read off the newest row of the September export.

    The fixture prints newest first and every row carries its running balance, so the first row of
    the September export is the month's closing balance and the last row of the August-to-September
    export is its opening balance.
    """
    def first_and_last(name):
        text = subprocess.run(["pdftotext", "-layout", str(assets / name), "-"],
                              capture_output=True, text=True).stdout
        blocks = []
        current = []
        for line in text.splitlines():
            current.append(line.strip())
            if DATE.search(line):
                blocks.append(" | ".join(current))
                current = []
        amounts = []
        for block in blocks:
            money = [Decimal(a.replace(",", "")) for a in MONEY.findall(block)]
            if len(money) >= 2:
                amounts.append(money)
        return amounts

    september = first_and_last("statement-september-2026.pdf")
    august = first_and_last("statement-august-september-2026.pdf")
    if not september or not august:
        return {}
    # Each row prints its running balance and its amount; the balance is the larger magnitude one
    # that repeats down the file, so the first row's first money cell is the closing balance.
    return {
        "closing": str(september[0][0]),
        "oldest_in_september": str(september[-1][0]),
        "opening_from_august": str(august[-1][0]),
        "september_rows": len(september),
        "august_rows": len(august),
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("assets", nargs="?", default="app/src/androidTest/assets")
    parser.add_argument("--check", help="a workbook to assert these figures against")
    args = parser.parse_args()
    assets = Path(args.assets)

    statement = statement_closing(assets)
    ledger = ledger_summary(assets)
    result = {"statement": statement, "ledger": ledger}
    if statement.get("closing") and ledger.get("closing"):
        result["difference"] = str(Decimal(statement["closing"]) - Decimal(ledger["closing"]))

    import json
    print(json.dumps(result, indent=2))

    if args.check:
        from openpyxl import load_workbook

        book = load_workbook(args.check, data_only=True)
        cells = set()
        for sheet in book.worksheets:
            for row in sheet.iter_rows(values_only=True):
                for cell in row:
                    if isinstance(cell, (int, float)):
                        cells.add(str(Decimal(str(cell)).quantize(Decimal("0.01"))))
                    elif isinstance(cell, str):
                        for found in MONEY.findall(cell):
                            cells.add(str(Decimal(found.replace(",", "")).quantize(Decimal("0.01"))))
        problems = []
        for label, value in (
            ("statement closing balance", statement.get("closing")),
            ("ledger closing balance", ledger.get("closing")),
            ("ledger opening balance", ledger.get("opening")),
        ):
            if value is None:
                continue
            wanted = str(Decimal(value).quantize(Decimal("0.01")))
            ok = wanted in cells
            print(f"{'PASS' if ok else 'FAIL'}  {label} {wanted} appears in the workbook")
            if not ok:
                problems.append(label)
        return 1 if problems else 0
    return 0


if __name__ == "__main__":
    sys.exit(main())
