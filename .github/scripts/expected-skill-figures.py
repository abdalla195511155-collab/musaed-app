#!/usr/bin/env python3
"""The figures each skill's output has to agree with, computed outside the app.

Usage: expected-skill-figures.py [ASSETS_DIR]   (default: app/src/androidTest/assets)

Why it exists: a skill's answer is checked against an expectation, not against itself. Everything
below is worked out here from the same fixture documents the run is given, with arithmetic of this
script's own, so a model that adds up the wrong column is caught by a number it never saw.

What this does not prove: these figures come from the fixture files the app parses, so they show the
answer is right about those files. They say nothing about a real ledger, which is a separate
question the reconciliation skill answers against an outside reference workbook.
"""
import csv
import json
import sys
from decimal import Decimal
from pathlib import Path

D = Decimal


def read_sheet(path, skip_title=True):
    """Every row of a generated workbook, as strings, with the title block dropped."""
    from openpyxl import load_workbook

    book = load_workbook(path, data_only=True)
    sheet = book.worksheets[0]
    rows = []
    for row in sheet.iter_rows(values_only=True):
        if all(cell is None for cell in row):
            continue
        rows.append(list(row))
    if skip_title and rows and len([c for c in rows[0] if c is not None]) == 1:
        rows = rows[1:]
    header = [str(c) for c in rows[0]]
    body = []
    for row in rows[1:]:
        body.append(dict(zip(header, row)))
    return header, body


def dec(value):
    return D(str(value))


def financial_statements(assets):
    _, rows = read_sheet(assets / "trial-balance-september-2026.xlsx")

    def total(kind, column):
        return sum((dec(r[column]) for r in rows if r["Type"] == kind), D("0"))

    def statement(column):
        revenue = total("Revenue", column)
        cogs = total("Cost of revenue", column)
        gross = revenue - cogs
        opex = total("Operating expense", column)
        operating = gross - opex
        other = total("Other income", column) - total("Other expense", column)
        pretax = operating + other
        tax = total("Tax", column)
        net = pretax - tax
        return {
            "revenue": str(revenue),
            "cost_of_revenue": str(cogs),
            "gross_profit": str(gross),
            "operating_expense": str(opex),
            "operating_income": str(operating),
            "other_net": str(other),
            "pretax_income": str(pretax),
            "tax": str(tax),
            "net_income": str(net),
            "gross_margin_pct": str((gross / revenue * 100).quantize(D("0.1"))),
            "operating_margin_pct": str((operating / revenue * 100).quantize(D("0.1"))),
            "net_margin_pct": str((net / revenue * 100).quantize(D("0.1"))),
        }

    current = statement("Current Period")
    prior = statement("Prior Period")
    budget = statement("Budget")
    return {
        "current": current,
        "prior": prior,
        "budget": budget,
        "variance_vs_prior": {
            "revenue": str(dec(current["revenue"]) - dec(prior["revenue"])),
            "revenue_pct": str(
                ((dec(current["revenue"]) - dec(prior["revenue"])) / dec(prior["revenue"]) * 100)
                .quantize(D("0.1"))
            ),
            "net_income": str(dec(current["net_income"]) - dec(prior["net_income"])),
        },
        "variance_vs_budget": {
            "revenue": str(dec(current["revenue"]) - dec(budget["revenue"])),
            "gross_profit": str(dec(current["gross_profit"]) - dec(budget["gross_profit"])),
            "net_income": str(dec(current["net_income"]) - dec(budget["net_income"])),
        },
    }


def variance_analysis(assets):
    _, rows = read_sheet(assets / "revenue-budget-q3-2026.xlsx")
    products = []
    for r in rows:
        bu, bp = dec(r["Budget Units"]), dec(r["Budget Price"])
        au, ap = dec(r["Actual Units"]), dec(r["Actual Price"])
        volume = (au - bu) * bp
        price = (ap - bp) * au
        products.append(
            {
                "product": r["Product"],
                "budget_revenue": str(bu * bp),
                "actual_revenue": str(au * ap),
                "total_variance": str(au * ap - bu * bp),
                "volume_effect": str(volume),
                "price_effect": str(price),
                # The identity the skill's own formula asks for: volume + price = total.
                "decomposition_checks": volume + price == au * ap - bu * bp,
            }
        )
    budget_total = sum((dec(p["budget_revenue"]) for p in products), D("0"))
    actual_total = sum((dec(p["actual_revenue"]) for p in products), D("0"))
    return {
        "products": products,
        "budget_total": str(budget_total),
        "actual_total": str(actual_total),
        "total_variance": str(actual_total - budget_total),
        "total_volume_effect": str(sum((dec(p["volume_effect"]) for p in products), D("0"))),
        "total_price_effect": str(sum((dec(p["price_effect"]) for p in products), D("0"))),
    }


def journal_entry(assets):
    _, rows = read_sheet(assets / "open-pos-september-2026.xlsx")
    accrual = [r for r in rows if str(r["Invoice Received"]).strip().upper() == "N"]
    invoiced = [r for r in rows if str(r["Invoice Received"]).strip().upper() == "Y"]
    by_account = {}
    for r in accrual:
        key = f"{r['Account Code']} {r['Account Name']}"
        by_account[key] = str(dec(by_account.get(key, "0")) + dec(r["Received Not Invoiced"]))
    return {
        "accrual_total": str(sum((dec(r["Received Not Invoiced"]) for r in accrual), D("0"))),
        "by_account": by_account,
        "accrued_pos": [r["PO Number"] for r in accrual],
        "excluded_invoiced_total": str(
            sum((dec(r["Received Not Invoiced"]) for r in invoiced), D("0"))
        ),
        "wrong_total_if_everything_accrued": str(
            sum((dec(r["Received Not Invoiced"]) for r in rows), D("0"))
        ),
        # The skill's own approval matrix: 50K-250K is the controller.
        "approval_level": "Controller",
    }


def journal_entry_prep(assets):
    _, rows = read_sheet(assets / "fixed-assets-september-2026.xlsx")
    by_class = {}
    total = D("0")
    for r in rows:
        monthly = (dec(r["Cost"]) - dec(r["Salvage"])) / dec(r["Useful Life (months)"])
        total += monthly
        by_class[r["Class"]] = str(dec(by_class.get(r["Class"], "0")) + monthly)
    return {
        "monthly_depreciation": str(total),
        "by_class": by_class,
        "asset_count": len(rows),
    }



def read_rows_by_header(path, first_header_cell):
    """Rows of a workbook whose header row is not the first row.

    The petty-cash statement has a title, a VAT-rate row and a blank line above its header, so the
    header is found by its first cell rather than assumed to be row one.
    """
    from openpyxl import load_workbook

    book = load_workbook(path, data_only=True)
    for sheet in book.worksheets:
        rows = [[c for c in row] for row in sheet.iter_rows(values_only=True)]
        for position, row in enumerate(rows):
            if row and str(row[0]).strip() == first_header_cell:
                header = [str(c).strip() if c is not None else "" for c in row]
                body = []
                for candidate in rows[position + 1:]:
                    if all(c is None or str(c).strip() == "" for c in candidate):
                        continue
                    record = dict(zip(header, candidate))
                    if str(record.get(first_header_cell, "")).strip().isdigit():
                        body.append(record)
                return body
    return []


def petty_cash(assets):
    """The petty-cash statement: totals, and the things visible only in the rows.

    The workbook carries no notes sheet, on purpose: what is worth flagging has to be noticed from
    the rows themselves - a tax number that is one digit short, two rows with no account code, a car
    charged to an administrative account, and one line that is two different purchases.
    """
    items = read_rows_by_header(assets / "petty-cash-september-2026.xlsx", "\u0645")
    # The statement's net and VAT cells are formulas with no cached result, so the split is worked
    # out here the way the sheet's own formulas do it: net rounded to the cent, VAT the remainder.
    rate = D("1.15")
    for row in items:
        gross = dec(row["\u0627\u0644\u0645\u0628\u0644\u063a \u0634\u0627\u0645\u0644 \u0627\u0644\u0636\u0631\u064a\u0628\u0629"])
        net_value = (gross / rate).quantize(D("0.01"), rounding="ROUND_HALF_UP")
        row["_net"] = net_value
        row["_vat"] = gross - net_value
    gross = sum((dec(r["\u0627\u0644\u0645\u0628\u0644\u063a \u0634\u0627\u0645\u0644 \u0627\u0644\u0636\u0631\u064a\u0628\u0629"]) for r in items), D("0"))
    net = sum((r["_net"] for r in items), D("0"))
    vat = sum((r["_vat"] for r in items), D("0"))
    short_tax = [r for r in items if len(str(r["\u0627\u0644\u0631\u0642\u0645 \u0627\u0644\u0636\u0631\u064a\u0628\u064a"]).strip()) != 15]
    no_code = [r for r in items if not str(r["\u0631\u0645\u0632 \u0627\u0644\u062d\u0633\u0627\u0628"] or "").strip()]
    return {
        "item_count": len(items),
        "gross_total": str(gross),
        "net_total": str(net),
        "vat_total": str(vat),
        "vat_rate": "15",
        "short_tax_number": [
            {"row": r["\u0645"], "vendor": r["\u0627\u0633\u0645 \u0627\u0644\u0634\u0631\u0643\u0629"],
             "number": str(r["\u0627\u0644\u0631\u0642\u0645 \u0627\u0644\u0636\u0631\u064a\u0628\u064a"]).strip()}
            for r in short_tax
        ],
        "rows_without_a_code": [
            {"row": r["\u0645"], "vendor": r["\u0627\u0633\u0645 \u0627\u0644\u0634\u0631\u0643\u0629"]} for r in no_code
        ],
        "car_coded_administrative": [
            {"row": r["\u0645"], "vendor": r["\u0627\u0633\u0645 \u0627\u0644\u0634\u0631\u0643\u0629"],
             "description": r["\u0627\u0644\u0628\u064a\u0627\u0646"],
             "code": str(r["\u0631\u0645\u0632 \u0627\u0644\u062d\u0633\u0627\u0628"])}
            for r in items if "\u0644\u0643\u0632\u0633" in str(r["\u0627\u0644\u0628\u064a\u0627\u0646"])
        ],
        "mixed_line": [
            {"row": r["\u0645"], "vendor": r["\u0627\u0633\u0645 \u0627\u0644\u0634\u0631\u0643\u0629"],
             "description": r["\u0627\u0644\u0628\u064a\u0627\u0646"]}
            for r in items
            if "\u063a\u062f\u0627\u0621" in str(r["\u0627\u0644\u0628\u064a\u0627\u0646"])
            and "\u0628\u0646\u0632\u064a\u0646" in str(r["\u0627\u0644\u0628\u064a\u0627\u0646"])
        ],
        "per_line_splits": [
            {"row": r["\u0645"], "net": str(r["_net"]), "vat": str(r["_vat"])}
            for r in items
        ],
    }


def close_management(assets):
    with open(assets / "close-tasks-september-2026.csv", newline="", encoding="utf-8") as handle:
        rows = list(csv.DictReader(handle))
    return {
        "task_count": len(rows),
        "task_ids": [r["Task ID"] for r in rows],
        "blocked": [r["Task ID"] for r in rows if r["Status"].strip().lower() == "blocked"],
        "at_risk": [r["Task ID"] for r in rows if r["Status"].strip().lower() == "at risk"],
        "complete": [r["Task ID"] for r in rows if r["Status"].strip().lower() == "complete"],
        "deadlines": {r["Task ID"]: r["Deadline"] for r in rows},
        "levels": {r["Task ID"]: r["Level"] for r in rows},
    }


def p2p(assets):
    with open(assets / "p2p-population-september-2026.csv", newline="", encoding="utf-8") as handle:
        rows = list(csv.DictReader(handle))
    failed_match = [r["Payment ID"] for r in rows if r["Three-Way Match"].strip().lower() == "no"]
    late_approval = [r["Payment ID"] for r in rows if r["Approval Date"] > r["Payment Date"]]
    _, controls = read_sheet(assets / "sox-controls-2026.xlsx")
    per_day = {}
    per_vendor = {}
    for r in rows:
        per_day[r["Payment Date"]] = per_day.get(r["Payment Date"], 0) + 1
        per_vendor[r["Vendor"]] = per_vendor.get(r["Vendor"], 0) + 1
    return {
        "population": len(rows),
        "total_value": str(sum((dec(r["Amount"]) for r in rows), D("0"))),
        "failed_three_way_match": failed_match,
        "failed_three_way_match_total": str(
            sum((dec(r["Amount"]) for r in rows if r["Payment ID"] in failed_match), D("0"))
        ),
        "approved_after_payment": late_approval,
        "approved_after_payment_total": str(
            sum((dec(r["Amount"]) for r in rows if r["Payment ID"] in late_approval), D("0"))
        ),
        # The three things about the population itself that a tester should notice without being
        # told: every day has the same count, every vendor the same count, and only two approvers.
        "payments_per_day": sorted(set(per_day.values())),
        "payments_per_vendor": sorted(set(per_vendor.values())),
        "approver_count": len({r["Approved By"] for r in rows}),
        # The skill's own sample-size table, per-transaction and small population (< 250):
        # low 20, moderate 30, high 40. Any of the three is a defensible size; 25 is the large-
        # population figure and is not, so the check names the band rather than one number.
        "sample_size_band": {"low": 20, "moderate": 30, "high": 40},
        "p2p_control_ids": [
            r["Control ID"] for r in controls if r["Control Area"] == "Procure to pay"
        ],
        "control_count": len(controls),
    }


def main(assets):
    assets = Path(assets)
    print(
        json.dumps(
            {
                "financial-statements": financial_statements(assets),
                "variance-analysis": variance_analysis(assets),
                "journal-entry": journal_entry(assets),
                "journal-entry-prep": journal_entry_prep(assets),
                "journal-entry-pettycash": petty_cash(assets),
                "close-management": close_management(assets),
                "audit-support": p2p(assets),
                "sox-testing": p2p(assets),
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "app/src/androidTest/assets")
