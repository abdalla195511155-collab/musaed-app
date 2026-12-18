#!/usr/bin/env python3
"""Checks the workbook polish pass on a workbook built to fail every one of its rules.

The pass lives in app/src/main/python/musaed_workbook.py and runs on the phone. This script runs
the same module on a laptop, on a workbook that carries exactly the three defects it exists to
fix, so a change that quietly stops fixing them fails the build instead of reaching a user:

* an amount with binary residue, 3063.37000000011, which is what a float sum looks like;
* a money column in General format, so 812500 prints without its thousands separator;
* a formula cell with no stored result, so a preview that does not recalculate shows a blank;
* an Arabic label with a leading (+), which joins the words of the label when a sheet is exported.

Run: python3 .github/scripts/check-workbook-polish.py
"""

import json
import os
import subprocess
import sys
import tempfile

import openpyxl

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
MODULE = os.path.join(ROOT, "app", "src", "main", "python", "musaed_workbook.py")


def build(path):
    workbook = openpyxl.Workbook()
    sheet = workbook.active
    sheet.title = "التسوية البنكية"
    sheet["A1"] = "البند"
    sheet["B1"] = "المبلغ"
    sheet["A2"] = "(+) إيداعات في الطريق"
    sheet["B2"] = 1172502.45
    sheet["A3"] = "مدفوعات معلقة"
    sheet["B3"] = 100.10
    sheet["A4"] = "الرصيد"
    sheet["B4"] = "=SUM(B2:B3)"
    # A money value openpyxl writes with sixteen significant digits: 613843.07 is saved as
    # 613843.0699999999, and it is the same double, so only the digits on disk show it.
    sheet["A11"] = "رصيد افتتاحي"
    sheet["B11"] = 613843.07
    sheet["A5"] = "الفرق"
    # 3063.37000000011 is what 3063.37 + 1e-11 looks like once binary floats have had it.
    sheet["B5"] = "=B4-B3+0.00000000001"
    sheet["B6"] = 3063.37000000011
    # A formula that cannot be evaluated strictly, because the cell it reads holds a word: this
    # is the shape that put «#VALUE!» in the reconciliation workbook's closing-difference cell.
    sheet["B7"] = "غير مذكور"
    sheet["B8"] = "=ROUND(B2-B7,2)"
    # And a cell that already carries an error value, as a file written elsewhere can.
    sheet["B9"] = "#VALUE!"
    # A cell that adds the two unavailable ones: a total that includes an unavailable figure is
    # itself unavailable, and must not quietly read as a number.
    sheet["B10"] = "=SUM(B8:B9)"
    # A count, not money: the audit-support control matrix printed «حجم العينة» as 4.00 and 60.00,
    # which reads as an amount. A count keeps a plain format.
    sheet["C1"] = "حجم العينة"
    sheet["C2"] = 60
    sheet["C3"] = 4
    # A column of sentences in a narrow column: the audit-support test steps rendered as a dense
    # block because the column was ten characters wide, and the cells sat at the bottom of the row.
    sheet["E1"] = "إجمالي المبلغ"
    sheet["E2"] = "الإجمالي"
    sheet["E3"] = 1172602.55
    sheet["F1"] = "ملاحظة المراجعة"
    sheet["F3"] = "Review note: checked by finance"
    sheet["G1"] = "Account Code"
    sheet["G2"] = 1001
    sheet["D1"] = "خطوات الاختبار"
    sheet["D2"] = (
        "1. جولة عمل لتتبع المعاملة من الإيداع إلى التسوية. 2. التحقق من إجراء المطابقة الشهري. "
        "3. مراجعة توقيع المدير المالي. 4. اختيار عينة من أربع عمليات شهرية ومراجعتها."
    )
    sheet.column_dimensions["D"].width = 10
    # A header row in English over Arabic content: the audit-support control matrix came out with
    # «Testing Steps» and «Sample Size» over Arabic cells, which is not a workpaper a client reads.
    controls = workbook.create_sheet("الضوابط")
    controls["A1"] = "Control Code"
    controls["B1"] = "Description"
    controls["C1"] = "Sample Size"
    controls["A2"] = "C-01"
    controls["B2"] = "مراجعة وتسوية حساب البنك شهرياً"
    controls["C2"] = 4
    workbook.save(path)


def main():
    if not os.path.isfile(MODULE):
        print("missing %s" % MODULE)
        return 1
    with tempfile.TemporaryDirectory() as folder:
        book = os.path.join(folder, "check.xlsx")
        build(book)
        result = subprocess.run(
            [sys.executable, MODULE, book], capture_output=True, text=True, check=False
        )
        if result.returncode != 0:
            print("the polish pass failed: %s%s" % (result.stdout, result.stderr))
            return 1
        report = json.loads(result.stdout.strip().splitlines()[-1])
        failures = []
        if not report.get("ok"):
            failures.append("polish did not report success: %s" % report)
        if report.get("cached", 0) < 2:
            failures.append("formula cells kept no stored value: %s" % report)
        if report.get("formatted", 0) < 2:
            failures.append("money cells were not formatted: %s" % report)
        if report.get("rounded", 0) < 1:
            failures.append("residue was not rounded: %s" % report)
        if report.get("labels", 0) < 1:
            failures.append("the leading sign was left in the Arabic label: %s" % report)
        if report.get("cleaned", 0) < 1:
            failures.append("no serialized residue was cleaned: %s" % report)
        if report.get("errors_fixed", 0) < 2:
            failures.append("an unavailable cell was not named: %s" % report)

        # The residue has to be gone from the digits on disk, not only from the value openpyxl
        # hands back: 613843.07 and 613843.0699999999 are the same double, so a value comparison
        # cannot tell them apart, and openpyxl writes every float with sixteen significant digits.
        import re
        import zipfile

        noisy = []
        with zipfile.ZipFile(book) as archive:
            for name in sorted(archive.namelist()):
                if not (name.startswith("xl/worksheets/sheet") and name.endswith(".xml")):
                    continue
                for found in re.findall(rb"<v>(-?\d+\.\d{3,})</v>", archive.read(name)):
                    noisy.append((name, found.decode("ascii")))
        if noisy:
            failures.append("numbers are still written with residue: %s" % (noisy[:4],))

        values = openpyxl.load_workbook(book, data_only=True)["التسوية البنكية"]
        formulas = openpyxl.load_workbook(book)["التسوية البنكية"]
        if values["B4"].value != 1172602.55:
            failures.append("the stored sum is wrong: %r" % (values["B4"].value,))
        if values["B5"].value != 1172502.45:
            failures.append("the stored difference is wrong: %r" % (values["B5"].value,))
        if values["B6"].value != 3063.37:
            failures.append("residue survived in a written cell: %r" % (values["B6"].value,))
        if formulas["B4"].value != "=SUM(B2:B3)":
            failures.append("the formula itself was lost: %r" % (formulas["B4"].value,))
        # The owner's rule, and the reason this check changed: a missing input must never resolve
        # into a number. B8 reads a cell holding a word and B9 already carried an error value;
        # both now say «غير متاح» instead of being given 0 or an implied figure, and B10, which
        # adds them, is unavailable too rather than reporting a total of zeros.
        if values["B8"].value != "غير متاح":
            failures.append("an unevaluable formula resolved into a number: %r" % (values["B8"].value,))
        if values["B9"].value != "غير متاح":
            failures.append("an error cell was resolved into a number: %r" % (values["B9"].value,))
        if values["B10"].value != "غير متاح":
            failures.append("a total over unavailable cells resolved into a number: %r" % (values["B10"].value,))
        for row in formulas.iter_rows():
            for cell in row:
                if isinstance(cell.value, str) and cell.value.strip().startswith("#"):
                    failures.append("an error value survived in %s: %r" % (cell.coordinate, cell.value))
        notes = [
            cell.value for row in formulas.iter_rows() for cell in row
            if isinstance(cell.value, str) and cell.value.startswith("ملاحظة:")
        ]
        if not notes:
            failures.append("the sheet does not say which cells are unavailable")
        elif "B8" not in notes[0] and "B9" not in notes[0]:
            failures.append("the note does not name the estimated cells: %r" % (notes[0],))
        label = formulas["A2"].value
        if not label.endswith("(+)"):
            failures.append("the sign was not moved to the end of the label: %r" % (label,))
        if formulas["B4"].number_format in ("General", ""):
            failures.append("the money cell kept the General format")
        count_format = formulas["C2"].number_format or ""
        if "." in count_format or "," in count_format:
            failures.append("a count was formatted as money: %r" % (count_format,))
        if not report.get("aligned"):
            failures.append("no cell was aligned: %s" % report)
        for row in formulas.iter_rows():
            for cell in row:
                if cell.value in (None, ""):
                    continue
                if (cell.alignment.vertical or "") != "top":
                    failures.append("a cell is not top-aligned: %s %r" % (cell.coordinate, cell.alignment.vertical))
        if not report.get("styled"):
            failures.append("the workpaper style was not applied: %s" % report)
        totals_fill = formulas["E2"].fill.fgColor.rgb or ""
        if "D9E1F2" not in totals_fill.upper():
            failures.append("a totals row is not filled the reference's way: %r" % (totals_fill,))
        note_fill = formulas["F3"].fill.fgColor.rgb or ""
        if "FCE4D6" not in note_fill.upper():
            failures.append("a review note is not filled the reference's way: %r" % (note_fill,))
        code = formulas["G2"]
        if code.number_format != "@" or not isinstance(code.value, str):
            failures.append("an account code is not text: %r %r" % (code.value, code.number_format))
        money = formulas["B4"].number_format or ""
        if money != "#,##0.00;(#,##0.00);-":
            failures.append("money is not the reference format: %r" % (money,))
        width = formulas.column_dimensions["D"].width or 0
        if width <= 10:
            failures.append("the column of sentences was not widened: %r" % (width,))
        controls = openpyxl.load_workbook(book)["الضوابط"]
        expected_headers = ["رقم الضابط", "الوصف", "حجم العينة"]
        got_headers = [controls.cell(row=1, column=index + 1).value for index in range(3)]
        if got_headers != expected_headers:
            failures.append("the English header row stayed English over Arabic content: %r" % (got_headers,))
        if not report.get("headers"):
            failures.append("no header was carried into the content's language: %s" % report)
        book_again = openpyxl.load_workbook(book)
        if book_again.calculation is None or not book_again.calculation.fullCalcOnLoad:
            failures.append("the workbook does not ask for a recalculation on load")

        if failures:
            for failure in failures:
                print("FAIL %s" % failure)
            return 1
        print("workbook polish: %s" % json.dumps(report, ensure_ascii=False))
        return 0


if __name__ == "__main__":
    sys.exit(main())
