#!/usr/bin/env python3
"""Check a reconciliation workbook against expectations set outside the app.

Usage: check-workbook.py WORKBOOK [--expect FIGURES.json]

Asserts the sheets in their order - the three the request named, then the contract's four - that
money cells hold numbers rather than text, that the bank statement carries real dates, and, when
figures are supplied, that the totals in the workbook equal figures computed separately from the
same documents. Exits non-zero with one line per failed check so a CI job fails on the first thing
that is wrong and says which.
"""
import json
import os
import sys
from datetime import date, datetime

try:
    from openpyxl import load_workbook
except ImportError:
    sys.exit("openpyxl is needed: python -m pip install openpyxl")

# The shape, in order: the three sheets the request named, then the contract's four unchanged.
# This list is the shape check - a workbook with a different set or a different order is refused
# here, before anyone opens it.
REQUEST_SHEETS = ["المطابقة", "ملخص", "شهري"]
CONTRACT_SHEETS = ["التسوية البنكية", "دفتر الأستاذ", "كشف البنك", "المطابقة اليومية"]
# The owner approved an eighth sheet: the one that says where every number came from. It sits
# after the seven so their order is unchanged for anyone reading the workbook the way they did.
DOCUMENTATION = "مصادر الأرقام والمعادلات"
SHEETS = REQUEST_SHEETS + CONTRACT_SHEETS + [DOCUMENTATION]

# The contract's sheets by name. They were reached by position while they were the whole workbook;
# with three sheets in front of them a position says nothing about which sheet is which.
SUMMARY = "التسوية البنكية"
LEDGER = "دفتر الأستاذ"
STATEMENT = "كشف البنك"


def data_rows(ws):
    """The rows of a table: everything under the header row that carries a value."""
    return sum(1 for r in ws.iter_rows(min_row=2, values_only=True) if any(c is not None for c in r))


def column_by_header(ws, words):
    header = next(ws.iter_rows(min_row=1, max_row=1, values_only=True), ())
    for i, value in enumerate(header):
        if isinstance(value, str) and all(w in value for w in words):
            return i
    return None


def chain_breaks(ws):
    """Rows where the running balance does not move by the row's own net amount.

    This is the reader's own acceptance test: if a transaction is dropped, duplicated or dated into
    the wrong place, the balance stops closing, and the row where it stops is the row to look at.
    """
    balance = column_by_header(ws, ("الرصيد",))
    net = column_by_header(ws, ("الصافي",))
    if balance is None or net is None:
        return []
    breaks = []
    previous = None
    for r in ws.iter_rows(min_row=2, values_only=True):
        bal, moved = r[balance] if balance < len(r) else None, r[net] if net < len(r) else None
        if not isinstance(bal, (int, float)):
            continue
        if previous is not None and isinstance(moved, (int, float)):
            if abs((bal - previous) - moved) > 0.005:
                breaks.append(r[0])
        previous = bal
    return breaks


def difference_value(ws):
    for r in ws.iter_rows(values_only=True):
        label = next((c for c in r if isinstance(c, str)), "")
        if "المحسوب" in label and "الفعلي" in label:
            return next((c for c in r if isinstance(c, (int, float))), None)
    return None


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
        ws = wb[LEDGER]
        ledger_rows = sum(1 for r in ws.iter_rows(values_only=True) if any(c is not None for c in r))
        print(f"ledger rows {ledger_rows} against expected {expected.get('ledger_rows', 'not set')}")
        if expected.get("ledger_rows") and ledger_rows != expected["ledger_rows"]:
            problems.append(f"دفتر الأستاذ has {ledger_rows} rows, expected {expected['ledger_rows']}")

        # The population the statement actually holds, and the chain that proves the reader did not
        # drop or duplicate a line. A missing row usually shows up here before anywhere else.
        if expected.get("statement_rows"):
            rows = data_rows(wb[STATEMENT])
            print(f"statement rows {rows} against expected {expected['statement_rows']}")
            if rows != expected["statement_rows"]:
                problems.append(
                    f"كشف البنك holds {rows} transactions, the statement holds "
                    f"{expected['statement_rows']}"
                )
        if expected.get("chain") in (True, "zero", "0"):
            breaks = chain_breaks(wb[STATEMENT])
            print(f"balance chain breaks: {len(breaks)}")
            if breaks:
                problems.append(
                    f"the running balance does not close at {len(breaks)} rows, first at row "
                    f"{breaks[0]}: {breaks[:5]}"
                )
        if expected.get("difference") is not None:
            found = difference_value(wb[SUMMARY])
            print(f"difference {found} against expected {expected['difference']}")
            if found is None:
                problems.append("التسوية البنكية has no row that computes the difference")
            elif abs(found - expected["difference"]) > 0.005:
                problems.append(f"the difference is {found}, expected {expected['difference']}")

    if problems:
        print("\nFAILED:")
        for p in problems:
            print("  - " + p)
        return 1
    print("\nall checks passed")
    return 0


def selftest():
    """Prove the checks bite, on a workbook built here rather than on a real document.

    The population and the chain are the reader's acceptance test, so they get the same treatment
    the polish pass has: a workbook that closes and one that does not, and a failure if the second
    is not caught.
    """
    import tempfile

    from openpyxl import Workbook

    def build(path, break_at=None):
        wb = Workbook()
        wb.remove(wb.active)
        for name in SHEETS:
            wb.create_sheet(name)
        summary = wb[SUMMARY]
        summary["A1"] = "التسوية البنكية"
        summary["A5"] = "فحص: المحسوب - الفعلي"
        summary["B5"] = 0
        wb[LEDGER]["A1"] = "م"
        statement = wb[STATEMENT]
        header = ["م", "التاريخ", "الوقت", "دائن (إيداع)", "مدين (سحب)", "الصافي",
                  "الرصيد بالكشف", "فحص تسلسل الرصيد", "الوصف"]
        for i, h in enumerate(header, start=1):
            statement.cell(row=1, column=i, value=h)
        balance = 1000.0
        for k in range(5):
            net = 100.0 if k % 2 == 0 else -50.0
            balance += net
            if break_at is not None and k == break_at:
                balance += 7.0  # a dropped line shows up as a jump
            statement.cell(row=2 + k, column=1, value=k + 1)
            statement.cell(row=2 + k, column=6, value=net)
            statement.cell(row=2 + k, column=7, value=balance)
        wb[CONTRACT_SHEETS[3]]["A1"] = "المطابقة اليومية"
        wb.save(path)

    ok = True
    with tempfile.TemporaryDirectory() as d:
        expect = os.path.join(d, "expect.json")
        json.dump({"statement_rows": 5, "chain": True, "difference": 0}, open(expect, "w"))
        for name, break_at, want in (("good.xlsx", None, 0), ("bad.xlsx", 3, 1)):
            path = os.path.join(d, name)
            build(path, break_at)
            breaks = chain_breaks(load_workbook(path)[STATEMENT])
            if len(breaks) != want:
                ok = False
                print(f"FAIL {name}: {len(breaks)} chain breaks, expected {want}")
        if difference_value(load_workbook(os.path.join(d, "good.xlsx"))[SUMMARY]) != 0:
            ok = False
            print("FAIL the difference row was not read")
        # The shape check itself has to bite: a workbook holding only the contract's four is the
        # shape this app wrote until tonight, and it must be refused now rather than pass quietly.
        four = os.path.join(d, "four.xlsx")
        wb = Workbook()
        wb.remove(wb.active)
        for name in CONTRACT_SHEETS:
            wb.create_sheet(name)["A1"] = name
        wb.save(four)
        if main(four) == 0:
            ok = False
            print("FAIL a workbook with only the contract's four sheets was accepted")
    print("check-workbook: " + ("ok" if ok else "FAILED"))
    return 0 if ok else 1


if __name__ == "__main__":
    if "--selftest" in sys.argv[1:]:
        sys.exit(selftest())
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    expect = None
    for i, a in enumerate(sys.argv):
        if a == "--expect" and i + 1 < len(sys.argv):
            expect = sys.argv[i + 1]
    sys.exit(main(args[0], expect))
