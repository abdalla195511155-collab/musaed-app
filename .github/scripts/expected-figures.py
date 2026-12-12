#!/usr/bin/env python3
"""The numbers the reconciliation workbook must contain, computed outside the app.

Reads the fixture documents the run is given and works the figures out here, with its own parser,
so the workbook is checked against an expectation and not against itself. Prints JSON.

What this does not prove: these figures come from the same fixture files the app parses, so they
show the workbook is right about those files. Whether the reconciliation itself is right about a
real statement is a separate question, answered only by the outside reference workbook.
"""
import json
import re
import sys
from decimal import Decimal
from pathlib import Path

MONEY = re.compile(r"-?\d[\d,]*\.\d{2}")


def money(text):
    return Decimal(text.replace(",", ""))


def statement_rows(pdf_text):
    """Every movement line in a statement export: a date, a description and a signed amount."""
    rows = []
    for line in pdf_text.splitlines():
        amounts = MONEY.findall(line)
        if len(amounts) >= 1 and re.search(r"\d{4}-\d{2}-\d{2}|\d{2}/\d{2}/\d{4}", line):
            rows.append(line)
    return rows


def main(directory):
    directory = Path(directory)
    docs = sorted(p for p in directory.iterdir() if p.suffix.lower() in (".pdf", ".csv", ".txt"))
    merged = set()
    debits = Decimal("0")
    credits = Decimal("0")
    for doc in docs:
        text = doc.read_text(errors="ignore") if doc.suffix != ".pdf" else ""
        if doc.suffix == ".pdf":
            import subprocess
            text = subprocess.run(["pdftotext", "-layout", str(doc), "-"],
                                  capture_output=True, text=True).stdout
        for line in statement_rows(text):
            key = re.sub(r"\s+", " ", line.strip())
            if key in merged:
                continue
            merged.add(key)
            amounts = [money(a) for a in MONEY.findall(line)]
            for a in amounts:
                if a < 0:
                    debits += -a
                else:
                    credits += a
    print(json.dumps({
        "documents": [d.name for d in docs],
        "merged_rows": len(merged),
        "debits": str(debits),
        "credits": str(credits),
        "net": str(credits - debits),
    }, indent=2))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else ".")
