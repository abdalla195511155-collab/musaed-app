#!/usr/bin/env python3
"""Builds the three files the live reconciliation test attaches, from invented numbers.

Why this exists: the live test used to attach the account holder's real bank statements and general
ledger, and this repository is a public one, so those bytes were published with it. Nothing here
reads or reproduces any real value. What it does reproduce is the *shape* the app has to cope with,
because a fixture that is easy to parse proves nothing:

  - two exports of the same account that each stop at 600 rows, one losing the newest rows and the
    other losing the oldest, so the month only exists as their union;
  - a printed running balance on every row that closes on every row, newest row first, so the
    reader's chain check has something real to check;
  - the same overlap in both exports, agreeing to the cent, because that is what makes the union
    possible instead of a guess;
  - 63 and 64 pages, ten transactions a page, with a cover page and closing pages of the kind a
    bank prints;
  - a general ledger with an opening balance row, a debit column and a credit column where exactly
    one of the two is filled per row, and a description column, which is how the ledger reader
    finds its columns;
  - a ledger that is deliberately not a copy of the statement: most rows match one to one, some
    exist only in the ledger, and the closing balance differs, so the reconciliation has a real
    difference to explain.

Run from the repository root:  python3 .github/scripts/make-live-fixtures.py
"""

import io
import random
import re
import zipfile
from datetime import datetime
from decimal import Decimal
from pathlib import Path

from openpyxl import Workbook
from reportlab import rl_config
from reportlab.lib.pagesizes import A4
from reportlab.pdfgen import canvas

# The same seed has to produce the same bytes, or every diff of a fixture is noise and a real change
# hides in it. reportlab stamps a creation time and a document id into every PDF unless it is told
# to be invariant, so it is told.
rl_config.invariant = 1

# An xlsx carries the same kind of stamp in its own properties.
FIXTURE_TIME = datetime(2026, 8, 1, 0, 0, 0)


def save_workbook(book, path):
    """Save an xlsx with every archive entry stamped at the fixture's own time.

    openpyxl writes the zip with the wall clock in each entry, so two runs of the same seed produce
    two different files for no reason. Rewriting the archive with one fixed timestamp is what makes
    the same seed produce the same bytes.
    """
    buffer = io.BytesIO()
    book.save(buffer)
    buffer.seek(0)
    with zipfile.ZipFile(buffer) as source:
        with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as target:
            for item in source.infolist():
                info = zipfile.ZipInfo(item.filename, date_time=(2026, 8, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                body = source.read(item.filename)
                if item.filename == "docProps/core.xml":
                    # openpyxl stamps the wall clock into dcterms:modified on the way out, whatever
                    # the workbook's own properties say, so the stamp is replaced here.
                    body = re.sub(
                        rb"<dcterms:modified[^>]*>[^<]*</dcterms:modified>",
                        b'<dcterms:modified xsi:type="dcterms:W3CDTF">2026-08-01T00:00:00Z'
                        b"</dcterms:modified>",
                        body,
                    )
                target.writestr(info, body)

ASSETS = Path("app/src/androidTest/assets")
TESTS = Path("app/src/test/resources/reconciliation")
SEED = 20261212

MOVEMENTS = 669          # the month as a whole
EXPORT_ROWS = 600        # each statement stops here
OVERLAP = 2 * EXPORT_ROWS - MOVEMENTS   # 531 rows in both, by construction
GL_POSTINGS = 314
GL_MATCHED = 273
ROWS_PER_PAGE = 10

CHANNELS = ["ATM", "BRANCH", "ONLINE", "POS", "TRANSFER", "STANDING ORDER"]
KINDS = [
    ("CARD PAYMENT", -1),
    ("TRANSFER OUT", -1),
    ("DIRECT DEBIT", -1),
    ("CASH WITHDRAWAL", -1),
    ("SALARY", +1),
    ("TRANSFER IN", +1),
    ("REFUND", +1),
]


def money(value: Decimal) -> str:
    """The way a statement prints an amount: thousands separators, two decimals, sign kept."""
    return f"{value:,.2f}"


def build_movements(rng):
    """669 movements with a running balance that closes on every row."""
    opening = Decimal("900000.00")
    balance = opening
    rows = []
    for i in range(MOVEMENTS):
        # 61 days from 1 August to 30 September, in order, so a date never runs past the month.
        day_index = min(60, i * 61 // MOVEMENTS)
        month, dom = (8, day_index + 1) if day_index < 31 else (9, day_index - 30)
        date = f"{dom:02d}/{month:02d}/2026"
        hijri = f"1448-{3 if month == 8 else 4:02d}-{min(dom, 29):02d}"
        clock = f"{rng.randint(8, 21):02d}:{rng.choice(['05', '17', '30', '45'])}"

        label, sign = KINDS[rng.randrange(len(KINDS))]
        amount = Decimal(rng.randrange(1500, 480000)) / Decimal(100)
        if sign < 0:
            amount = -amount
        balance = (balance + amount).quantize(Decimal("0.01"))
        rows.append(
            {
                "date": date,
                "hijri": hijri,
                "time": clock,
                "channel": CHANNELS[rng.randrange(len(CHANNELS))],
                "description": f"{label} REF {rng.randrange(10**8, 10**9)}",
                "amount": amount,
                "balance": balance,
            }
        )
    return opening, rows


def statement_pages(rows, cover_lines, footer_lines, pages_wanted):
    """Splits rows into pages of ten, then pads with furniture pages to reach the page count."""
    pages = [cover_lines]
    for start in range(0, len(rows), ROWS_PER_PAGE):
        pages.append(rows[start:start + ROWS_PER_PAGE])
    while len(pages) < pages_wanted:
        pages.append(footer_lines(len(pages) + 1, pages_wanted))
    return pages


def write_statement(path, pages, account, title):
    pdf = canvas.Canvas(str(path), pagesize=A4)
    width, height = A4
    for number, page in enumerate(pages, start=1):
        y = height - 50
        pdf.setFont("Helvetica", 9)
        pdf.drawString(40, y, f"{title} - synthetic fixture - page {number} of {len(pages)}")
        y -= 18
        pdf.drawString(40, y, f"Account {account}")
        y -= 22
        if isinstance(page, list) and page and isinstance(page[0], str):
            for line in page:          # a furniture page: cover or closing summary
                pdf.drawString(40, y, line)
                y -= 13
        else:
            pdf.setFont("Helvetica-Bold", 9)
            pdf.drawString(40, y, "CHANNEL   BALANCE   AMOUNT   DESCRIPTION   TIME   HIJRI   DATE")
            y -= 14
            pdf.setFont("Helvetica", 9)
            for row in page:
                # One cell per line, in the order the reader rebuilds a row from: channel, the
                # running balance, the amount, the description, then the time, the Hijri date and
                # the Gregorian date that closes the row.
                for cell in (
                    row["channel"],
                    money(row["balance"]),
                    money(row["amount"]),
                    row["description"],
                    row["time"],
                    row["hijri"],
                    row["date"],
                ):
                    pdf.drawString(40, y, cell)
                    y -= 9
                y -= 5
        pdf.showPage()
    pdf.save()


def write_ledger(path, opening, postings):
    book = Workbook()
    book.properties.created = FIXTURE_TIME
    book.properties.modified = FIXTURE_TIME
    sheet = book.active
    sheet.title = "GL"
    sheet.append(
        [
            "Account", "Date", "Journal", "Description", "Debit", "Credit",
            "Journal No", "Doc No", "Type",
        ]
    )
    sheet.append(
        ["1101 Bank", None, "OPEN", "Opening balance", float(opening), None, None, None, "Opening"]
    )
    # The three reference columns a real GL export carries, drawn from their own generator on a
    # seed of their own: the statements and the postings come from the shared seed, and drawing
    # from it here would move every figure the reconciliation is pinned to for a reason that has
    # nothing to do with these columns.
    references = random.Random(SEED + 7)
    for position, posting in enumerate(postings, start=1):
        if posting["journal"] == "JOURNAL":
            entry_type = "Journal Entry"
        elif posting["debit"]:
            entry_type = "Bank Receipt"
        else:
            entry_type = "Bank Payment"
        sheet.append(
            [
                "1101 Bank",
                posting["date"],
                posting["journal"],
                posting["description"],
                float(posting["debit"]) if posting["debit"] else None,
                float(posting["credit"]) if posting["credit"] else None,
                16090000 + position,
                references.randrange(100000, 999999),
                entry_type,
            ]
        )
    save_workbook(book, str(path))


def main():
    rng = random.Random(SEED)
    opening, movements = build_movements(rng)

    # Each export stops at 600 rows. One loses the newest 69, the other the oldest 69, so neither
    # holds the month on its own and the overlap is exactly 531 rows, agreeing to the cent.
    newest_first = list(reversed(movements))
    september = newest_first[:EXPORT_ROWS]
    august_september = newest_first[MOVEMENTS - EXPORT_ROWS:]

    september_pages = statement_pages(
        september,
        [
            "ACCOUNT STATEMENT",
            "Period 01/09/2026 to 30/09/2026",
            "This document is generated test data. Every name and every amount is invented.",
        ],
        lambda n, total: [f"Statement continued - page {n} of {total}", "No transactions on this page."],
        63,
    )
    august_pages = statement_pages(
        august_september,
        [
            "ACCOUNT STATEMENT",
            "Period 01/08/2026 to 30/09/2026",
            "This document is generated test data. Every name and every amount is invented.",
        ],
        lambda n, total: [f"Statement continued - page {n} of {total}", "No transactions on this page."],
        64,
    )

    # The ledger: most of it matches a statement row one to one, some of it exists only here, and
    # the closing balance is deliberately different so the reconciliation has a difference to explain.
    matched = rng.sample(movements, GL_MATCHED)
    postings = []
    for row in matched:
        amount = row["amount"]
        postings.append(
            {
                "date": row["date"],
                "journal": "BANK",
                "description": row["description"],
                "debit": amount if amount > 0 else Decimal("0"),
                "credit": -amount if amount < 0 else Decimal("0"),
            }
        )
    for i in range(GL_POSTINGS - GL_MATCHED):
        amount = Decimal(rng.randrange(2500, 190000)) / Decimal(100)
        incoming = i % 3 == 0
        postings.append(
            {
                "date": f"{(i % 28) + 1:02d}/{9 if i % 2 else 8:02d}/2026",
                "journal": "JOURNAL",
                "description": f"LEDGER ONLY ENTRY {1000 + i}",
                "debit": amount if incoming else Decimal("0"),
                "credit": Decimal("0") if incoming else amount,
            }
        )
    rng.shuffle(postings)

    ASSETS.mkdir(parents=True, exist_ok=True)
    write_statement(ASSETS / "statement-september-2026.pdf", september_pages, "0000000000000000", "STATEMENT")
    write_statement(
        ASSETS / "statement-august-september-2026.pdf", august_pages, "0000000000000000", "STATEMENT"
    )
    write_ledger(ASSETS / "gl-september-2026.xlsx", opening, postings)

    # The unit tests used to read the account holder's real statements and ledger from here. They
    # were purged from every commit for good reason, so the same synthetic documents are written
    # for them too: one generator, one shape, no real data anywhere in the tree.
    TESTS.mkdir(parents=True, exist_ok=True)
    write_statement(TESTS / "statement-september-2026.pdf", september_pages, "0000000000000000", "STATEMENT")
    write_statement(
        TESTS / "statement-august-september-2026.pdf", august_pages, "0000000000000000", "STATEMENT"
    )
    write_ledger(TESTS / "gl-september-2026.xlsx", opening, postings)

    print(f"movements={MOVEMENTS} overlap={OVERLAP} statement_rows={len(september)}/{len(august_september)}")
    print(f"ledger postings={len(postings)} matched={GL_MATCHED} ledger_only={GL_POSTINGS - GL_MATCHED}")
    print(f"statement closing={money(september[0]['balance'])} opening={money(september[-1]['balance'] - september[-1]['amount'])}")


if __name__ == "__main__":
    main()
