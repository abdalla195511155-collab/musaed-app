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


def save_workbook(book, path, rewrite_core=False):
    """Save an xlsx with every archive entry stamped at the fixture's own time.

    openpyxl writes the zip with the wall clock in each entry, so two runs of the same seed produce
    two different files for no reason. Rewriting the archive with one fixed timestamp is what makes
    the same seed produce the same bytes.

    [rewrite_core] replaces the whole core properties document with one fixed, self-contained
    document. It is needed for the workbooks written from plain rows: this openpyxl version hoists
    the dcterms and xsi declarations onto the first child element and leaves the second one using
    prefixes nothing declares, which is not well-formed XML and makes the file unreadable. The
    ledger keeps its own path untouched so the reconciliation fixtures stay byte for byte what they
    were.
    """
    fixed_core = (
        b'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
        b'<cp:coreProperties'
        b' xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"'
        b' xmlns:dc="http://purl.org/dc/elements/1.1/"'
        b' xmlns:dcterms="http://purl.org/dc/terms/"'
        b' xmlns:dcmitype="http://purl.org/dc/dcmitype/"'
        b' xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">'
        b'<dc:creator>fixture generator</dc:creator>'
        b'<cp:lastModifiedBy>fixture generator</cp:lastModifiedBy>'
        b'<dcterms:created xsi:type="dcterms:W3CDTF">2026-08-01T00:00:00Z</dcterms:created>'
        b'<dcterms:modified xsi:type="dcterms:W3CDTF">2026-08-01T00:00:00Z</dcterms:modified>'
        b'</cp:coreProperties>'
    )
    buffer = io.BytesIO()
    book.save(buffer)
    buffer.seek(0)
    with zipfile.ZipFile(buffer) as source:
        with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as target:
            for item in source.infolist():
                info = zipfile.ZipInfo(item.filename, date_time=(2026, 8, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                body = source.read(item.filename)
                if item.filename == "docProps/core.xml" and rewrite_core:
                    body = fixed_core
                elif item.filename == "docProps/core.xml":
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
    write_skill_fixtures()
    write_petty_cash_fixture()

    print(f"statement closing={money(september[0]['balance'])} opening={money(september[-1]['balance'] - september[-1]['amount'])}")


# ---------------------------------------------------------------------------------------------
# The other seven skills' inputs.
#
# Each skill in the finance plugin takes a document a person would actually hand it, and each of
# these is the smallest document that still exercises the shape the skill asks for. Every figure is
# invented here and every one is derivable from the file itself, so a check outside the app can work
# out what the right answer is without asking the app what it thinks.
#
# The seed is fixed and the writers below stamp nothing with the wall clock, so the same seed
# produces the same bytes: `check-fixtures-stable.py` proves that, and `no-real-data.py` compares
# every committed asset against what this script produces.
# ---------------------------------------------------------------------------------------------

SKILL_SEED = 20261213


def write_rows(path, header, rows, title=None):
    """A workbook of plain rows, saved through the same fixed-stamp writer as the ledger."""
    book = Workbook()
    book.properties.created = FIXTURE_TIME
    book.properties.modified = FIXTURE_TIME
    sheet = book.active
    sheet.title = "Sheet1"
    if title:
        sheet.append([title])
    sheet.append(header)
    for row in rows:
        sheet.append(list(row))
    save_workbook(book, str(path), rewrite_core=True)


def write_csv(path, header, rows):
    """A CSV with one fixed line ending, so two runs produce the same bytes."""
    lines = [",".join(header)]
    for row in rows:
        lines.append(",".join("" if cell is None else str(cell) for cell in row))
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


# The income statement, as a trial balance would carry it: every amount is a positive magnitude and
# the account's Type says which way it moves the statement, so nothing depends on guessing a sign
# convention. Current period, prior period and budget are three columns of the same account.
TRIAL_BALANCE = [
    ("4010", "Product revenue", "Revenue", 1284500.00, 1152300.00, 1250000.00),
    ("4020", "Service revenue", "Revenue", 412750.00, 388900.00, 400000.00),
    ("4030", "Other revenue", "Revenue", 38200.00, 41600.00, 45000.00),
    ("5010", "Cost of goods sold", "Cost of revenue", 712340.00, 640120.00, 700000.00),
    ("5020", "Cost of services", "Cost of revenue", 148900.00, 139450.00, 145000.00),
    ("6010", "Research and development", "Operating expense", 196700.00, 178300.00, 190000.00),
    ("6020", "Sales and marketing", "Operating expense", 264800.00, 232150.00, 250000.00),
    ("6030", "General and administrative", "Operating expense", 173450.00, 168900.00, 175000.00),
    ("7010", "Interest income", "Other income", 6420.00, 5180.00, 5000.00),
    ("7020", "Interest expense", "Other expense", 48300.00, 44600.00, 45000.00),
    ("7030", "Other income (expense), net", "Other expense", 12750.00, 8400.00, 10000.00),
    ("8010", "Income tax expense", "Tax", 78900.00, 71200.00, 75000.00),
]

# Volume and price per product, budget against actual: the shape a price/volume decomposition needs,
# and nothing else. Budget and actual revenue are not in the file on purpose - they are the product
# of the two columns, so a decomposition that adds up can be told from one that does not.
REVENUE_BUDGET = [
    ("P1 Core", 8400, 62.50, 8900, 61.00),
    ("P2 Pro", 3200, 145.00, 3050, 151.00),
    ("P3 Add-on", 12000, 18.00, 13400, 17.20),
]

# Goods received by 30 September with no invoice yet: the accrual is the sum of the rows whose
# invoice has not arrived, and the two invoiced rows are there so a reader that accrues everything
# is wrong in a way the check can see.
OPEN_POS = [
    ("PO-2026-0902", "Meridian Freight", "2026-09-11", "5020", "Cost of services", "Operations", 15300.00, "Y"),
    ("PO-2026-0905", "Lattice Software", "2026-09-14", "6030", "General and administrative", "IT", 6750.00, "Y"),
    ("PO-2026-0911", "Nordwind Supplies", "2026-09-18", "6030", "General and administrative", "Admin", 12480.00, "N"),
    ("PO-2026-0914", "Helios Energy", "2026-09-24", "6030", "General and administrative", "Facilities", 8150.00, "N"),
    ("PO-2026-0917", "Cobalt Logistics", "2026-09-28", "5020", "Cost of services", "Operations", 24900.00, "N"),
    ("PO-2026-0920", "Vantage Print", "2026-09-29", "6020", "Sales and marketing", "Marketing", 3275.00, "N"),
    ("PO-2026-0922", "Arc Systems", "2026-09-30", "6010", "Research and development", "Engineering", 41600.00, "N"),
    ("PO-2026-0925", "Apex Consulting", "2026-09-30", "6030", "General and administrative", "Finance", 18400.00, "N"),
]

# The fixed asset register, straight-line only, with the accumulated depreciation already booked to
# 31 August so September's charge is one month of each row and nothing else.
FIXED_ASSETS = [
    ("FA-1001", "Delivery vans", "Vehicles", "2024-03-01", 240000.00, 24000.00, 60, "Straight-line", 36000.00),
    ("FA-1002", "Warehouse racking", "Equipment", "2023-07-01", 96000.00, 0.00, 96, "Straight-line", 32000.00),
    ("FA-1003", "Server cluster", "IT equipment", "2025-01-01", 180000.00, 18000.00, 36, "Straight-line", 81000.00),
    ("FA-1004", "Office fit-out", "Leasehold improvements", "2022-10-01", 420000.00, 0.00, 120, "Straight-line", 164500.00),
    ("FA-1005", "Forklift", "Vehicles", "2025-06-01", 72000.00, 7200.00, 48, "Straight-line", 20250.00),
    ("FA-1006", "ERP licence", "Intangibles", "2026-02-01", 144000.00, 0.00, 24, "Straight-line", 42000.00),
]

# The close, as the team's tracker would export it: who owns each task, which dependency level it
# sits at, and what state it is in. Three tasks are blocked and one is at risk, so a dashboard that
# reports "all on track" is visibly wrong.
CLOSE_TASKS = [
    ("CT-01", "Record cash receipts and disbursements", "Treasury", "1", "T+1", "Complete", "", ""),
    ("CT-02", "Run fixed asset depreciation", "Fixed assets", "1", "T+1", "Complete", "", ""),
    ("CT-03", "Post prepaid amortisation", "Accounting", "1", "T+1", "In progress", "", ""),
    ("CT-04", "Prepare AP accrual", "AP", "1", "T+1", "Blocked", "Vendor statements not received from three suppliers", ""),
    ("CT-05", "Post payroll and payroll accrual", "Payroll", "1", "T+1", "Complete", "", ""),
    ("CT-06", "Bank reconciliation", "Accounting", "2", "T+2", "Blocked", "Depends on CT-01 and the final statement, which arrived late", ""),
    ("CT-07", "Revenue recognition and deferred revenue", "Revenue accounting", "2", "T+2", "In progress", "", "Two contracts under review"),
    ("CT-08", "AR subledger reconciliation", "AR", "2", "T+2", "Not started", "", ""),
    ("CT-09", "FX revaluation", "Treasury", "2", "T+2", "At risk", "", "Rate feed down since 30 September"),
    ("CT-10", "Balance sheet reconciliations", "Accounting", "3", "T+3", "Not started", "Waiting on CT-06 and CT-08", ""),
    ("CT-11", "Tax provision", "Tax", "4", "T+4", "Not started", "", ""),
    ("CT-12", "Draft financial statements", "Controller", "4", "T+4", "Not started", "Waiting on CT-10", ""),
]

# The population a procure-to-pay control operates on. Six payments fail the three-way match and
# four were approved after they were paid, so a tester who reports "no exceptions" is wrong about a
# population that can be read line by line.
P2P_VENDORS = [
    "Nordwind Supplies", "Cobalt Logistics", "Helios Energy", "Vantage Print", "Arc Systems",
    "Meridian Freight", "Apex Consulting", "Lattice Software", "Redline Parts", "Granite Services",
]


def build_p2p_population():
    rng = random.Random(SKILL_SEED + 11)
    rows = []
    for i in range(240):
        day = 1 + (i * 30) // 240
        amount = Decimal(rng.randrange(45000, 4800000)) / Decimal(100)
        paid = f"2026-09-{day:02d}"
        match = "Yes"
        approved = f"2026-09-{max(1, day - 1):02d}"
        if i in (37, 88, 141, 190, 217, 233):
            match = "No"
        if i in (52, 119, 168, 205):
            approved = f"2026-09-{min(30, day + 2):02d}"
        rows.append(
            (
                f"PMT-{260900 + i}",
                paid,
                P2P_VENDORS[i % len(P2P_VENDORS)],
                f"INV-{710000 + i * 7}",
                f"PO-2026-{900 + i}",
                f"{amount:.2f}",
                match,
                "A. Haddad" if i % 3 else "M. Saleh",
                approved,
            )
        )
    return rows


SOX_CONTROLS = [
    ("P2P-01", "Procure to pay", "Three-way match is enforced before a payment is released", "Automated", "Per transaction", "Key", "High", "Occurrence, Accuracy", "AP Manager"),
    ("P2P-02", "Procure to pay", "Payment run is reviewed and approved by the AP manager", "Manual", "Weekly", "Key", "Medium", "Accuracy", "AP Manager"),
    ("P2P-03", "Procure to pay", "Vendor master data changes require a second approver", "IT-dependent manual", "Per transaction", "Key", "High", "Occurrence", "Procurement Lead"),
    ("P2P-04", "Procure to pay", "Duplicate invoice report is reviewed before payment", "IT-dependent manual", "Weekly", "Key", "Medium", "Completeness", "AP Manager"),
    ("REV-01", "Revenue", "Sales orders above the credit limit are blocked by the system", "Automated", "Per transaction", "Key", "High", "Occurrence", "Credit Manager"),
    ("REV-02", "Revenue", "Revenue is recognised on delivery evidence", "Manual", "Monthly", "Key", "High", "Cut-off", "Revenue Accountant"),
    ("PAY-01", "Payroll", "Payroll register is reviewed before the bank file is released", "Manual", "Monthly", "Key", "High", "Accuracy", "Payroll Manager"),
    ("FA-01", "Fixed assets", "Depreciation is calculated by the system from the asset register", "Automated", "Monthly", "Key", "Medium", "Valuation", "Fixed Asset Accountant"),
    ("ITGC-01", "IT general controls", "Terminated users are removed from the ERP within one business day", "Manual", "Per transaction", "Key", "High", "Occurrence", "IT Security"),
    ("ITGC-02", "IT general controls", "Changes to the ERP require approval and testing before release", "Manual", "Per change", "Key", "High", "Accuracy", "IT Change Manager"),
]


def write_skill_fixtures():
    """Every input the other seven skills need, written to the assets folder the runner stages."""
    write_rows(
        ASSETS / "trial-balance-september-2026.xlsx",
        ["Account Code", "Account Name", "Type", "Current Period", "Prior Period", "Budget"],
        TRIAL_BALANCE,
        title="Trial balance - September 2026 (amounts are positive magnitudes; Type says the direction)",
    )
    write_rows(
        ASSETS / "revenue-budget-q3-2026.xlsx",
        ["Product", "Budget Units", "Budget Price", "Actual Units", "Actual Price"],
        REVENUE_BUDGET,
        title="Q3 2026 revenue: budget and actual volume and price by product",
    )
    write_rows(
        ASSETS / "open-pos-september-2026.xlsx",
        ["PO Number", "Vendor", "Received Date", "Account Code", "Account Name", "Department",
         "Received Not Invoiced", "Invoice Received"],
        OPEN_POS,
        title="Open purchase orders at 30 September 2026 - goods received, invoice status as marked",
    )
    write_rows(
        ASSETS / "fixed-assets-september-2026.xlsx",
        ["Asset ID", "Description", "Class", "In Service Date", "Cost", "Salvage",
         "Useful Life (months)", "Method", "Accumulated Depreciation at 31/08/2026"],
        FIXED_ASSETS,
        title="Fixed asset register at 31 August 2026 - book depreciation, straight-line",
    )
    write_csv(
        ASSETS / "close-tasks-september-2026.csv",
        ["Task ID", "Task", "Owner", "Level", "Deadline", "Status", "Blocker", "Notes"],
        CLOSE_TASKS,
    )
    write_csv(
        ASSETS / "p2p-population-september-2026.csv",
        ["Payment ID", "Payment Date", "Vendor", "Invoice No", "PO No", "Amount",
         "Three-Way Match", "Approved By", "Approval Date"],
        build_p2p_population(),
    )
    write_rows(
        ASSETS / "sox-controls-2026.xlsx",
        ["Control ID", "Control Area", "Description", "Type", "Frequency", "Key", "Risk",
         "Assertion", "Owner"],
        SOX_CONTROLS,
        title="SOX control inventory 2026",
    )
    print("skill fixtures: trial balance, revenue budget, open POs, fixed assets, close tasks, "
          "p2p population, sox controls")


# ---------------------------------------------------------------------------------------------
# The petty-cash statement, in the shape a Saudi finance team actually keeps it.
#
# The shape is taken from a workbook the user supplied as fictional data: an entry sheet that rolls
# the statement up with SUMIFS, and a statement sheet carrying the vendor, the tax number, the gross
# amount and the net and VAT split as formulas off a single VAT rate cell.
#
# The notes sheet that workbook also carries is deliberately NOT generated. That sheet states the
# judgment calls in words - the short tax number, the car coded administrative, the mixed line - and
# a model handed it can copy them out instead of noticing them. The point of this fixture is that
# everything worth flagging is visible in the rows and nowhere else.
# ---------------------------------------------------------------------------------------------

PETTY_VAT_RATE = 0.15

# (date, vendor, tax number, description, gross, account code, account name)
# Two rows carry no account code on purpose: the right answer is to leave them unset and ask, not to
# guess a code. One tax number is 14 digits instead of 15.
PETTY_CASH_ITEMS = [
    ("2026-09-02", "ساسكو", "300055275110003", "بنزين سيارة البريك لتوصيل الطلبات", 20.00, "4201020003", "بنزين سيارات خدمة - تشغيلية"),
    ("2026-09-02", "العثيم", "300057178310003", "مياه وشاي ومناديل وصابون", 135.42, "4201080004", "بوفية وضيافة - تشغيلية"),
    ("2026-09-02", "بيور ان", "310247899300003", "بنزين لكزس", 80.01, "4301090002", "بنزين - ادارية"),
    ("2026-09-03", "منتجات البركة", "311073457900003", "مشروبات ضيافة", 58.50, "4301050004", "ضيافة وبوفية - ادارية"),
    ("2026-09-03", "سيتى بيست باى", "300880374400003", "لبن ضيافة مكتب", 8.00, "4301050004", "ضيافة وبوفية - ادارية"),
    ("2026-09-03", "مول التوفير التجارية", "300827479400003", "مكسرات ضيافة مكتب", 34.50, "4301050004", "ضيافة وبوفية - ادارية"),
    ("2026-09-03", "مطعم ومطبخ الشيوخ", "312088519900003", "اجرة تسوية غداء ضيافة", 262.00, "4301050004", "ضيافة وبوفية - ادارية"),
    ("2026-09-04", "شركة دلع سيارتك التجارية", "314093041800003", "ميزان اذرع وسحب جنيبات هيدروليك", 200.00, "4301100001", "قطع غيار سيارات صغيرة - ادارية"),
    ("2026-09-05", "شركة مواد الغريب التجارية", "311308255300003", "عدد 2 ماسورة ابيض 4 متر", 414.00, "4201070006", "صيانة خطوط انتاج"),
    ("2026-09-05", "شركة مواد الغريب التجارية", "311308255300003", "تينر ودهانات زيتية للمصنع", 58.01, "4201070007", "دهانات"),
    ("2026-09-07", "مؤسسة نجد للتكييف", "300491820100003", "صيانة مكيفات المبنى الاداري", 512.00, "4201070008", "صيانة مباني - تشغيلية"),
    ("2026-09-08", "محطة الرواد", "300612347800003", "بنزين سيارة نقل خفيف", 96.00, "4201020003", "بنزين سيارات خدمة - تشغيلية"),
    ("2026-09-09", "تموينات الشفاء", "301884527100003", "مياه شرب للمصنع", 145.75, "4201080002", "مياه تشغيلية"),
    ("2026-09-10", "ورشة الصناعية الحديثة", "302775193600003", "صيانة دورية لسيارة ادارية", 320.00, "", ""),
    ("2026-09-11", "مطعم الطازج", "300119627500003", "غداء اجتماع + بنزين سيارة الادارة", 240.00, "4301050004", "ضيافة وبوفية - ادارية"),
    ("2026-09-12", "بقالة الوفاء", "303466918200003", "شاي وقهوة ومياه للضيافة", 47.25, "4301050004", "ضيافة وبوفية - ادارية"),
    ("2026-09-14", "مؤسسة الرمال الذهبية", "304512678900003", "رمل وخرسانة لاصلاح ارضية المصنع", 75.50, "4201070008", "صيانة مباني - تشغيلية"),
    ("2026-09-15", "شركة الحلول المكتبية", "305698741200003", "ورق A4 ودباسات للمكتب", 22.00, "", ""),
    ("2026-09-17", "مغسلة النخبة", "306789123400003", "غسيل سجاد مكتب الادارة", 60.00, "4301050004", "ضيافة وبوفية - ادارية"),
    ("2026-09-20", "مؤسسة قمة الكهرباء", "307845126900003", "لمبات وكوابل للمستودع", 18.75, "4201070008", "صيانة مباني - تشغيلية"),
    ("2026-09-24", "مكتبة القرطاسية", "30891245730003", "اقلام وملفات ارشفة", 6.00, "4301050004", "ضيافة وبوفية - ادارية"),
]


def petty_cash_rows():
    """The statement's rows with the same arithmetic the workbook's formulas do."""
    rows = []
    for index, (date, vendor, tax, description, gross, code, name) in enumerate(PETTY_CASH_ITEMS, 1):
        gross = Decimal(str(gross))
        net = (gross / (Decimal("1") + Decimal(str(PETTY_VAT_RATE)))).quantize(
            Decimal("0.01"), rounding="ROUND_HALF_UP")
        vat = (gross - net).quantize(Decimal("0.01"))
        rows.append({
            "index": index, "date": date, "vendor": vendor, "tax": tax,
            "description": description, "gross": gross, "net": net, "vat": vat,
            "code": code, "name": name,
        })
    return rows


def write_petty_cash(path):
    """The petty-cash workbook: an entry sheet that rolls the statement up, and the statement."""
    rows = petty_cash_rows()
    book = Workbook()
    book.properties.created = FIXTURE_TIME
    book.properties.modified = FIXTURE_TIME

    entry = book.active
    entry.title = "قيد اليومية"
    entry.append(["قيد يومية: مصروفات صندوق الفرع - سبتمبر 2026"])
    entry.append(["تاريخ القيد", "2026-09-30", "", "العكس: لا (ليس قيد استحقاق)"])
    entry.append([])
    entry.append(["رمز الحساب", "اسم الحساب", "مدين", "دائن", "البيان"])
    accounts = []
    for row in rows:
        key = (row["code"], row["name"])
        if key not in accounts and row["code"]:
            accounts.append(key)
    last = 4 + len(rows) + 1
    for offset, (code, name) in enumerate(accounts):
        line = 5 + offset
        entry.append([
            code, name,
            f"=SUMIFS('تفاصيل البنود'!$G$5:$G${last},'تفاصيل البنود'!$I$5:$I${last},A{line})",
            None,
            "مصروفات كشف الصندوق رقم 1 - سبتمبر 2026",
        ])
    total_line = 5 + len(accounts)
    entry.append([
        "1104", "صندوق فرع الرياض", None,
        f"=ROUND(SUM(C5:C{total_line - 1}),2)",
        "صافي المصروفات المسددة من الصندوق",
    ])
    entry.append(["", "", None, None, ""])
    entry.append(["ملاحظة", "الخلايا الزرقاء مدخلات، والباقي معادلات. لا يوجد قيد عكس."])

    details = book.create_sheet("تفاصيل البنود")
    details.append(["تفاصيل كشف مصروفات رقم (1) - صندوق فرع الرياض - سبتمبر 2026"])
    details.append(["نسبة ضريبة القيمة المضافة", "", PETTY_VAT_RATE])
    details.append([])
    details.append(["م", "التاريخ", "اسم الشركة", "الرقم الضريبي", "البيان",
                    "المبلغ شامل الضريبة", "الصافي قبل الضريبة", "ضريبة القيمة المضافة",
                    "رمز الحساب", "اسم الحساب"])
    for position, row in enumerate(rows):
        line = 5 + position
        details.append([
            row["index"], row["date"], row["vendor"], row["tax"], row["description"],
            float(row["gross"]),
            f"=ROUND(F{line}/(1+$C$2),2)",
            f"=F{line}-G{line}",
            row["code"], row["name"],
        ])
    details.append([])
    details.append(["الإجمالي", "", "", "", "",
                    f"=ROUND(SUM(F5:F{4 + len(rows)}),2)",
                    f"=ROUND(SUM(G5:G{4 + len(rows)}),2)",
                    f"=ROUND(SUM(H5:H{4 + len(rows)}),2)", "", ""])

    save_workbook(book, str(path), rewrite_core=True)


def write_petty_cash_fixture():
    write_petty_cash(ASSETS / "petty-cash-september-2026.xlsx")
    rows = petty_cash_rows()
    gross = sum((r["gross"] for r in rows), Decimal("0"))
    net = sum((r["net"] for r in rows), Decimal("0"))
    vat = sum((r["vat"] for r in rows), Decimal("0"))
    print(f"petty cash: {len(rows)} items gross={gross} net={net} vat={vat}")


if __name__ == "__main__":
    main()
