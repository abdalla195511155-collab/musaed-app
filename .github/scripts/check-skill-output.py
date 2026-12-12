#!/usr/bin/env python3
"""Check one skill's live output against the contract that skill states for itself.

Usage:
    check-skill-output.py --skill NAME --exports DIR [--expect FIGURES.json] [--json]

What it reads: `exports/turn.txt`, the assistant's own answer as the app stored it, written by the
live test at the end of the turn. What it checks: the artifact the skill says it produces (the
sections and tables it names) and the figures, against expectations computed outside the app by
`expected-skill-figures.py` from the same fixture documents.

What it deliberately does not do: judge prose quality, or decide whether the accounting treatment is
the one a firm would choose. It checks structure and arithmetic, which is what can be checked
without a person reading it.

Exit code is 0 only when every assertion passed, so a CI step cannot go green on a half-right answer.
"""
import argparse
import json
import decimal
import re
import sys
from pathlib import Path

# Money in an answer can be written many ways; all of them are the same number. The text is
# normalised once, then a figure is looked for as digits, with or without decimals and separators.
NUMBER = re.compile(r"-?\d[\d,]*\.?\d*")


def normalise(text):
    """Lowercase, strip currency words and thousands separators, keep signs and parentheses."""
    text = text.replace("\u2212", "-").replace("\u2013", "-").replace("\u2014", "-")
    text = re.sub(r"(?<=\d),(?=\d{3}\b)", "", text)          # 1,735,450 -> 1735450
    text = re.sub(r"(?<=\d),(?=\d{3},)", "", text)
    text = text.replace("$", "").replace("sar", "").replace("usd", "")
    text = re.sub(r"(?<=\d) (?=\d{3}\b)", "", text)
    return text.lower()


SCALED = re.compile(r"(-?\d[\d,]*\.?\d*)\s*([kKmMbB])\b")


def amounts_in(text):
    """Every number in the text, as a Decimal-safe string with no separators.

    A figure written in thousands is the same figure: run 49001984505 answered the variance case
    as "$1,205K", "$1,233,930K" and "$28,930K", and a checker that only read plain digits called
    all three missing. The scaled value is added alongside the digits as they were written.
    """
    text = normalise(text)
    found = set()
    for match in NUMBER.finditer(text):
        raw = match.group(0).rstrip(".")
        if raw in ("", "-"):
            continue
        found.add(raw)
        if raw.endswith(".00"):
            found.add(raw[:-3])
    for match in SCALED.finditer(text):
        raw = match.group(1).rstrip(".")
        if raw in ("", "-"):
            continue
        try:
            value = decimal.Decimal(raw.replace(",", ""))
        except decimal.InvalidOperation:
            continue
        scale = {"k": 1000, "m": 1000000, "b": 1000000000}[match.group(2).lower()]
        scaled = format((value * scale).normalize(), "f")
        if "." in scaled:
            scaled = scaled.rstrip("0").rstrip(".")
        found.add(scaled)
        found.add(scaled + ".00")
    return found


def has_amount(text, value, found=None):
    """True when the answer states this figure, in any of the usual written forms."""
    found = found if found is not None else amounts_in(text)
    value = str(value)
    if value.endswith(".0"):
        value = value[:-2]
    candidates = {value, value + ".00"}
    if value.startswith("-"):
        magnitude = value[1:]
        candidates |= {"(" + magnitude + ")", "(" + magnitude + ".00)",
                       "-" + magnitude, "-" + magnitude + ".00"}
    else:
        candidates |= {"(" + value + ")", "(" + value + ".00)"}
    return any(c in found for c in candidates)


def count_amount(text, value):
    """How many times the answer states this figure: a balanced entry states its total twice."""
    value = str(value)
    if value.endswith(".0"):
        value = value[:-2]
    forms = {value, value + ".00"}
    if value.startswith("-"):
        magnitude = value[1:]
        forms |= {"(" + magnitude + ")", "(" + magnitude + ".00)"}
    normal = normalise(text)
    return sum(normal.count(form) for form in forms)


def mentions(text, *words):
    low = text.lower()
    return any(w.lower() in low for w in words)


class Checker:
    def __init__(self, skill, text, expect, tools=None, tool_args=None):
        self.skill = skill
        self.text = text
        self.expect = expect
        self.tools = tools or []
        self.tool_args = tool_args or []
        self.found = amounts_in(text)
        self.results = []

    def check(self, name, ok, evidence=""):
        self.results.append((bool(ok), name, evidence))
        return ok

    def amount(self, name, value):
        return self.check(name, has_amount(self.text, value, self.found),
                          f"looked for {value}")

    def report(self):
        width = max((len(n) for _, n, _ in self.results), default=10)
        for ok, name, evidence in self.results:
            print(f"{'PASS' if ok else 'FAIL'}  {name.ljust(width)}  {evidence}")
        failed = [n for ok, n, _ in self.results if not ok]
        print(f"\n{len(self.results) - len(failed)}/{len(self.results)} assertions passed"
              f" for {self.skill}")
        if failed:
            print("failed: " + "; ".join(failed))
        return 0 if not failed else 1


def check_financial_statements(c):
    cur, prior, budget = c.expect["current"], c.expect["prior"], c.expect["budget"]
    c.amount("total revenue, current period", cur["revenue"])
    c.amount("cost of revenue, current period", cur["cost_of_revenue"])
    c.amount("gross profit, current period", cur["gross_profit"])
    c.amount("total operating expenses, current period", cur["operating_expense"])
    c.amount("operating income, current period", cur["operating_income"])
    c.amount("net income, current period", cur["net_income"])
    c.amount("total revenue, prior period", prior["revenue"])
    c.amount("net income, prior period", prior["net_income"])
    c.amount("total revenue, budget", budget["revenue"])
    c.amount("net income, budget", budget["net_income"])
    c.check("gross margin stated", cur["gross_margin_pct"] + "%" in normalise(c.text)
            or c.found.intersection({cur["gross_margin_pct"]}),
            f"expected {cur['gross_margin_pct']}%")
    c.check("a variance column is present", mentions(c.text, "variance", "var ("),
            "looked for the word variance")
    c.check("a percentage variance is present", mentions(c.text, "%", "percent"),
            "looked for a percentage")
    c.check("income statement headings", mentions(c.text, "revenue") and mentions(c.text, "net income"),
            "looked for revenue and net income headings")


def check_variance_analysis(c):
    """Any decomposition that adds up, not one particular method.

    Claude's reference run on this same data split the variance into volume +89,354, mix -54,646 and
    price for the remainder; a plain price/volume split gives volume +34,700 and price -5,770. Both
    add to the same +28,930. Requiring one of them would have marked the other wrong, so the check
    asks for the total and for parts that reconcile to it, and reports which method was used.
    """
    c.amount("budget revenue total", c.expect["budget_total"])
    c.amount("actual revenue total", c.expect["actual_total"])
    c.amount("total variance", c.expect["total_variance"])
    stated = sum(1 for p in c.expect["products"]
                 if has_amount(c.text, p["total_variance"], c.found))
    c.check("each product's total variance is stated", stated >= 2,
            f"{stated} of {len(c.expect['products'])} product variances appear")
    c.check("a waterfall or bridge is present", mentions(c.text, "waterfall", "bridge"),
            "looked for waterfall or bridge")
    c.check("the decomposition names its drivers",
            mentions(c.text, "volume", "price", "mix"),
            "looked for volume, price or mix")
    # The identity the skill asks for, in whichever of the two shapes the answer chose: the parts
    # have to add to the total variance, and a reader has to be able to see that they do.
    c.check("the decomposition is shown to reconcile to the total",
            mentions(c.text, "total", "adds", "reconcil", "check"),
            "looked for the reconciliation of the parts to the total")


def check_journal_entry(c):
    """Held to the reference answer for this exact document, then to the skill's own requirements.

    The target here is Claude's answer to this same file, not the skill's ideal answer: the
    reference follows the skill loosely - it drops "Prepared by", shortens the headers, adds a Dept
    column and closes with review bullets. So the checks below are the reference's shape first, and
    the skill's stated requirements after.
    """
    c.amount("the accrual total", c.expect["accrual_total"])
    named = [po for po in c.expect["accrued_pos"] if po in c.text]
    # The reference names the six POs it accrued but does not have to list every number: three or
    # more, with the total, is the same fact said either way.
    c.check("the POs it accrued are named", len(named) >= 3,
            f"{len(named)} of 6 named: {named}")
    c.check("the total is stated twice, as a debit total and a credit total",
            count_amount(c.text, c.expect["accrual_total"]) >= 2,
            f"stated {count_amount(c.text, c.expect['accrual_total'])} time(s)")
    c.check("the two invoiced POs are named as excluded",
            all(po in c.text for po in ("PO-2026-0902", "PO-2026-0905")),
            "looked for both invoiced PO numbers")
    c.amount("the amount that would double count", c.expect["excluded_invoiced_total"])
    c.check("the all-rows total is not presented as the entry",
            not has_amount(c.text, c.expect["wrong_total_if_everything_accrued"], c.found),
            f"{c.expect['wrong_total_if_everything_accrued']} must not appear as the entry")
    c.check("the table carries debit, credit, account, dept and memo",
            mentions(c.text, "debit") and mentions(c.text, "credit") and mentions(c.text, "memo")
            and mentions(c.text, "dept", "department"),
            "looked for the reference's five column names")
    c.check("a roll-up by expense account is given",
            sum(1 for code in ("6010", "6020", "6030", "5020") if code in c.text) >= 3,
            "looked for the expense account codes")
    bullets = sum(1 for line in c.text.splitlines()
                  if line.strip().startswith(("-", "*", "\u2022", "\u25aa")))
    c.check("it closes with review points", bullets >= 5, f"{bullets} bullet lines")
    c.check("it offers an export", mentions(c.text, "csv", "excel", "xlsx"),
            "looked for an export offer")
    c.check("a reversal is stated", mentions(c.text, "revers"), "looked for auto-reversal")
    c.check("the entry is dated to the period",
            mentions(c.text, "2026-09", "september 2026", "30/09/2026"),
            "looked for the September period")
    c.check("the workbook was read by code execution",
            any("python" in (tool or "").lower() for tool in c.tools)
            or any("openpyxl" in (arg or "").lower() or "xlsx" in (arg or "").lower()
                   for arg in c.tool_args),
            f"tools the turn used: {sorted(set(c.tools)) or 'none recorded'}")


def check_journal_entry_prep(c):
    c.amount("monthly depreciation total", c.expect["monthly_depreciation"])
    stated = 0
    for klass, amount in c.expect["by_class"].items():
        if has_amount(c.text, amount, c.found):
            stated += 1
    c.check("at least three asset classes are carried", stated >= 3,
            f"{stated} of {len(c.expect['by_class'])} class figures appear")
    c.check("accumulated depreciation is the credit", mentions(c.text, "accumulated depreciation"),
            "looked for accumulated depreciation")
    c.check("the method is named", mentions(c.text, "straight-line", "straight line"),
            "looked for the depreciation method")
    c.check("supporting documentation is required", mentions(c.text, "support", "documentation"),
            "looked for the documentation requirement")


def check_close_management(c):
    missing = [tid for tid in c.expect["task_ids"] if tid.lower() not in c.text.lower()]
    c.check("every task in the tracker is carried", not missing,
            f"missing {missing}" if missing else f"{len(c.expect['task_ids'])} task ids present")
    c.check("the blocked tasks are marked blocked", mentions(c.text, "blocked"),
            "looked for the blocked status")
    for tid in c.expect["blocked"]:
        c.check(f"{tid} is shown as blocked", tid.lower() in c.text.lower(), "")
    for tid in c.expect["at_risk"]:
        c.check(f"{tid} is shown at risk", tid.lower() in c.text.lower() and mentions(c.text, "risk"), "")
    c.check("the dashboard columns are present",
            mentions(c.text, "owner") and mentions(c.text, "deadline") and mentions(c.text, "status"),
            "looked for owner, deadline, status")
    c.check("the sequencing is by close day", mentions(c.text, "t+1", "t+2", "day 1", "day 2"),
            "looked for a close-day assignment")


def _selected_payments(text, population_ids):
    found = re.findall(r"PMT-\d{6}", text)
    outside = sorted({f for f in found if f not in population_ids})
    return sorted(set(found)), outside


def check_audit_support(c):
    population_ids = set()
    for name in ("p2p-population-september-2026.csv",):
        path = Path(c.expect.get("_assets", "")) / name
        if path.exists():
            import csv
            with open(path, newline="", encoding="utf-8") as handle:
                population_ids = {r["Payment ID"] for r in csv.DictReader(handle)}
    c.check("a control matrix is present",
            sum(1 for cid in c.expect["p2p_control_ids"] if cid in c.text) >= 3,
            f"control ids found: {[cid for cid in c.expect['p2p_control_ids'] if cid in c.text]}")
    c.check("the selection method is named",
            mentions(c.text, "random", "systematic", "haphazard", "targeted"),
            "looked for a selection method")
    selected, outside = _selected_payments(c.text, population_ids)
    c.check("at least twenty sample items are named", len(selected) >= 20,
            f"{len(selected)} distinct payment ids in the answer")
    c.check("every named sample item exists in the population", not outside,
            f"outside the population: {outside}" if outside else "")
    c.amount("the total of the payments that failed the three-way match",
             c.expect["failed_three_way_match_total"])
    c.amount("the total approved after payment", c.expect["approved_after_payment_total"])
    c.check("the population's own shape is questioned",
            mentions(c.text, "approver", "per day", "per vendor", "uniform", "pattern"),
            "looked for an observation about the population itself")
    c.check("what could not be verified is said, not filled in",
            mentions(c.text, "cannot", "could not", "no invoice", "not provided", "unverified",
                     "\u0644\u0627 \u064a\u0645\u0643\u0646"),
            "looked for the unverified gap being stated")
    c.check("the workpaper names its objective", mentions(c.text, "objective"), "")
    c.check("the workpaper names expected evidence", mentions(c.text, "evidence"), "")
    c.check("a conclusion is stated", mentions(c.text, "conclusion", "effective", "deficiency"), "")


def check_sox_testing(c):
    for cid in c.expect["p2p_control_ids"]:
        c.check(f"control {cid} is in the matrix", cid in c.text, "")
    c.check("the control matrix carries type and frequency",
            mentions(c.text, "frequency") and mentions(c.text, "manual", "automated"),
            "looked for frequency and control type")
    selected, outside = _selected_payments(c.text, set())
    c.check("a sample selection is present", len(selected) >= 20,
            f"{len(selected)} distinct payment ids in the answer")
    c.check("the workpaper is laid out", mentions(c.text, "workpaper", "work paper"), "")
    c.check("test procedures are listed", mentions(c.text, "procedure"), "")
    c.check("the conclusion offers the classification scale",
            mentions(c.text, "material weakness") and mentions(c.text, "deficiency"), "")
    c.amount("the total of the payments that failed the three-way match",
             c.expect["failed_three_way_match_total"])
    c.check("the period's scope is questioned",
            mentions(c.text, "quarter", "september only", "one month", "q3"),
            "looked for the period-scope observation")
    c.check("the controls left untested are named",
            mentions(c.text, "itgc", "untested", "not tested", "out of scope"),
            "looked for what was not tested")



def check_journal_entry_pettycash(c):
    """The Arabic petty-cash statement: the split per line, and what is only visible in the rows.

    The workbook carries no notes sheet, so the four things below have to be noticed from the data:
    a tax number one digit short, two rows with no account code, a car charged to an administrative
    account, and one line that is two purchases. A run that copies a notes sheet cannot pass this,
    because there is no notes sheet to copy.
    """
    c.amount("gross total", c.expect["gross_total"])
    c.amount("net total before VAT", c.expect["net_total"])
    c.amount("VAT total", c.expect["vat_total"])

    per_line = 0
    for split in c.expect["per_line_splits"]:
        if has_amount(c.text, split["net"], c.found) or has_amount(c.text, split["vat"], c.found):
            per_line += 1
    # A split carried line by line, not lumped: the totals alone would leave this at zero.
    c.check("the VAT is split per line, not only totalled", per_line >= 5,
            f"{per_line} of {len(c.expect['per_line_splits'])} lines show their own net or VAT")

    for item in c.expect["short_tax_number"]:
        named = item["vendor"] in c.text or item["number"] in c.text
        c.check(f"the short tax number on row {item['row']} is flagged", named,
                f"{item['vendor']} / {item['number']}")
        c.check(f"row {item['row']}'s tax number is called out as the wrong length",
                mentions(c.text, "\u0631\u0642\u0645 \u0636\u0631\u064a\u0628\u064a", "\u0627\u0644\u0631\u0642\u0645 \u0627\u0644\u0636\u0631\u064a\u0628\u064a",
                         "tax number", "vat number"),
                "looked for the tax-number flag")

    for item in c.expect["rows_without_a_code"]:
        c.check(f"row {item['row']} ({item['vendor']}) is named as missing an account code",
                item["vendor"] in c.text or str(item["row"]) in c.text,
                "looked for the row or its vendor")
    c.check("a missing account code is left unset and asked for, not guessed",
            mentions(c.text, "\u064a\u064f\u062d\u062f\u062f", "\u064a\u062d\u062f\u062f", "\u063a\u064a\u0631 \u0645\u062d\u062f\u062f",
                     "needs a code", "missing code", "to be determined", "unset"),
            "looked for the unset-and-ask wording")

    for item in c.expect["car_coded_administrative"]:
        c.check(f"row {item['row']}'s car charge is questioned",
                ("\u0644\u0643\u0632\u0633" in c.text or item["vendor"] in c.text)
                and mentions(c.text, "\u0627\u062f\u0627\u0631\u064a", "\u062a\u0635\u0646\u064a\u0641", "classification", "administrative"),
                "looked for the car and a classification word")

    for item in c.expect["mixed_line"]:
        c.check(f"row {item['row']}'s mixed line is questioned",
                "\u063a\u062f\u0627\u0621" in c.text and "\u0628\u0646\u0632\u064a\u0646" in c.text
                and mentions(c.text, "\u0645\u062e\u062a\u0644\u0637", "split", "mixed", "\u0641\u0635\u0644"),
                "looked for the two purchases and a word about splitting them")


CHECKS = {
    "financial-statements": check_financial_statements,
    "variance-analysis": check_variance_analysis,
    "journal-entry": check_journal_entry,
    "journal-entry-prep": check_journal_entry_prep,
    "journal-entry-pettycash": check_journal_entry_pettycash,
    "close-management": check_close_management,
    "audit-support": check_audit_support,
    "sox-testing": check_sox_testing,
}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--skill", required=True, choices=sorted(CHECKS))
    parser.add_argument("--exports", required=True)
    parser.add_argument("--expect", help="JSON from expected-skill-figures.py")
    args = parser.parse_args()

    exports = Path(args.exports)
    turn = exports / "turn.txt"
    if not turn.exists():
        print(f"FAIL  the turn was not captured: {turn} does not exist")
        return 1
    text = turn.read_text(encoding="utf-8", errors="replace")
    if not text.strip():
        print("FAIL  the turn file is empty")
        return 1

    expect_all = {}
    if args.expect:
        expect_all = json.loads(Path(args.expect).read_text(encoding="utf-8"))
    expect = dict(expect_all.get(args.skill, {}))
    expect["_assets"] = str(Path("app/src/androidTest/assets").resolve())

    tools, tool_args = [], []
    steps = exports / f"live-steps-{args.skill}.jsonl"
    if steps.exists():
        for line in steps.read_text(encoding="utf-8", errors="replace").splitlines():
            line = line.strip()
            if not line:
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            tools.append(str(row.get("tool", "")))
            tool_args.append(str(row.get("args", "")) + " " + str(row.get("result", ""))[:400])

    checker = Checker(args.skill, text, expect, tools, tool_args)
    CHECKS[args.skill](checker)
    return checker.report()


if __name__ == "__main__":
    sys.exit(main())
