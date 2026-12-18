"""The last hand on a workbook the app is about to hand over.

A model writes a workbook in Python, and three things it does not do on its own are the three
things a person sees first when they open the file:

* a currency cell arrives as `3063.37000000011`, because the arithmetic was done in binary
  floats and nothing rounded it;
* a numeric column arrives in General format, so `3063.37` prints as `3063.37` only by luck
  and `3063.4` prints with no second decimal;
* a formula cell arrives with no cached result, so a preview that does not recalculate shows a
  blank where the number should be.

and, on the page, every cell sits at the bottom of its row and a column of sentences is eight
characters wide, so the workpaper reads as a wall rather than as a table.

This module fixes those on the saved file, without touching anything it does not understand: a
value is only rounded when it is float residue (within a millionth of a two-decimal number), a
format is only set on a cell that holds a number, a formula's cached value is only written when
the formula could be evaluated exactly, and a column is only widened when it holds a sentence.
Anything else is left as the author wrote it.
"""

import json
import os
import re
import shutil
import tempfile
import zipfile

try:
    import openpyxl
    from openpyxl.styles import Alignment
    from openpyxl.utils import column_index_from_string, get_column_letter
except Exception:  # pragma: no cover - the runtime always ships openpyxl
    openpyxl = None

# Claude's own workbooks write money as #,##0.00;(#,##0.00);- : a negative in parentheses and a
# zero as a dash, which is what a workpaper a client reads looks like. Ours carried [Red] instead,
# which is a warning colour where the reference uses a bracket.
MONEY_FORMAT = '#,##0.00;(#,##0.00);-'
# The two fills the reference uses and we never set: a totals row, and the review notes.
TOTAL_FILL = 'D9E1F2'
NOTE_FILL = 'FCE4D6'
TOTAL_WORDS = ("إجمالي", "الإجمالي", "اجمالي", "الاجمالي", "total", "totals", "grand total")
NOTE_WORDS = ("ملاحظة", "ملاحظات", "note", "notes", "review note")
CODE_WORDS = ("code", "رمز", "كود", "account no", "account number", "رقم الحساب", "رقم القيد")
# A cell whose value is within this of a two-decimal number was rounded by binary arithmetic,
# not authored with more precision: 0.0731 is a real four-decimal number and stays as it is.
RESIDUE = 1e-6

_REF = re.compile(r"^(\$?[A-Za-z]{1,3}\$?\d+)$")
_RANGE = re.compile(r"^(\$?[A-Za-z]{1,3}\$?\d+):(\$?[A-Za-z]{1,3}\$?\d+)$")


def _is_formula(value):
    return isinstance(value, str) and value.startswith("=")


def _numbers_only(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _residue(value):
    """The value rounded to cents when it is float residue, else None."""
    if not _numbers_only(value):
        return None
    try:
        rounded = round(float(value), 2)
    except (OverflowError, ValueError):
        return None
    if rounded == value:
        return None
    if abs(float(value) - rounded) <= RESIDUE:
        return rounded
    return None


class _Evaluator:
    """Evaluates the formulas a workbook of this kind actually contains, or gives up.

    SUM/ROUND/ABS/MIN/MAX/AVERAGE/COUNT over cells and ranges, cross-sheet references, the four
    operators and parentheses. Anything else raises, and the caller then leaves the formula
    without a cached value rather than writing a number it made up.
    """

    def __init__(self, workbook, lenient=False):
        self.workbook = workbook
        # Lenient reads a cell that holds a word as zero instead of refusing: that is the number
        # the rest of the sheet implies when a figure is not stated, and it is only used to keep
        # an error value out of a finished workbook, never to claim the figure is known.
        self.lenient = lenient
        self.values = {}
        for sheet in workbook.worksheets:
            cells = {}
            for row in sheet.iter_rows():
                for cell in row:
                    # Formulas are kept here too: a formula that reads another formula has to see
                    # it, and a formula that cannot be evaluated has to stop the one that reads it
                    # rather than quietly count as nothing.
                    cells[cell.coordinate] = cell.value
            self.values[sheet.title] = cells
        self.stack = set()

    def cell(self, sheet_title, coordinate):
        key = (sheet_title, coordinate)
        if key in self.stack:
            raise ValueError("circular")
        self.stack.add(key)
        try:
            raw = self.values.get(sheet_title, {}).get(coordinate)
            if _is_formula(raw):
                return self.formula(sheet_title, raw)
            if _numbers_only(raw):
                return float(raw)
            if raw is None or raw == "":
                return 0.0
            if self.lenient and isinstance(raw, str):
                return 0.0
            raise ValueError("not a number: %r" % (raw,))
        finally:
            self.stack.discard(key)

    def formula(self, sheet_title, text):
        body = text[1:] if text.startswith("=") else text
        tokens = self._tokenize(body)
        value = self._expression(tokens, sheet_title)
        return value

    # ---------------------------------------------------------------- tokens

    def _tokenize(self, body):
        out = []
        index = 0
        while index < len(body):
            char = body[index]
            if char.isspace():
                index += 1
                continue
            if char in "+-*/(),":
                out.append(char)
                index += 1
                continue
            if char == "'":
                end = body.index("'", index + 1)
                name = body[index + 1:end]
                if body[end + 1:end + 2] != "!":
                    raise ValueError("bad sheet reference")
                out.append(("sheet", name))
                index = end + 2
                continue
            remainder = body[index:]
            range_match = re.match(r"\$?[A-Za-z]{1,3}\$?\d+:\$?[A-Za-z]{1,3}\$?\d+", remainder)
            if range_match:
                # A range before a cell: `B5:B7` starts like the cell `B5`, and reading it as one
                # is how every SUM over a column used to fail to evaluate.
                out.append(("range", range_match.group(0)))
                index += len(range_match.group(0))
                continue
            match = re.match(r"[A-Za-z_][A-Za-z0-9_.]*", remainder)
            if match:
                word = match.group(0)
                after = body[index + len(word):]
                if after.startswith("!"):
                    out.append(("sheet", word))
                    index += len(word) + 1
                    continue
                if after.startswith("("):
                    out.append(("func", word.upper()))
                    index += len(word)
                    continue
                if _REF.match(word):
                    out.append(("ref", word))
                    index += len(word)
                    continue
                raise ValueError("unknown word: %s" % word)
            match = re.match(r"\d+(?:\.\d+)?", body[index:])
            if match:
                out.append(("num", float(match.group(0))))
                index += len(match.group(0))
                continue
            raise ValueError("cannot read %r" % body[index:index + 10])
        return out

    # ---------------------------------------------------------------- grammar

    def _expression(self, tokens, sheet):
        value = self._term(tokens, sheet)
        while tokens and tokens[0] in "+-":
            operator = tokens.pop(0)
            right = self._term(tokens, sheet)
            value = value + right if operator == "+" else value - right
        return value

    def _term(self, tokens, sheet):
        value = self._factor(tokens, sheet)
        while tokens and tokens[0] in "*/":
            operator = tokens.pop(0)
            right = self._factor(tokens, sheet)
            if operator == "*":
                value = value * right
            else:
                if right == 0:
                    if self.lenient:
                        value = 0.0
                        continue
                    raise ValueError("division by zero")
                value = value / right
        return value

    def _factor(self, tokens, sheet):
        if not tokens:
            raise ValueError("unexpected end")
        token = tokens.pop(0)
        if token == "-":
            return -self._factor(tokens, sheet)
        if token == "+":
            return self._factor(tokens, sheet)
        if token == "(":
            value = self._expression(tokens, sheet)
            if not tokens or tokens.pop(0) != ")":
                raise ValueError("missing )")
            return value
        if isinstance(token, tuple):
            kind, payload = token
            if kind == "num":
                return payload
            if kind == "ref":
                return self.cell(sheet, payload.replace("$", "").upper())
            if kind == "sheet":
                if not tokens:
                    raise ValueError("sheet with no cell")
                reference = tokens.pop(0)
                if not isinstance(reference, tuple) or reference[0] not in ("ref", "range"):
                    raise ValueError("sheet without a cell")
                if reference[0] == "ref":
                    return self.cell(payload, reference[1].replace("$", "").upper())
                return self._range_total(reference[1], payload)
            if kind == "range":
                raise ValueError("a range outside a function")
            if kind == "func":
                return self._call(payload, tokens, sheet)
        raise ValueError("unexpected token %r" % (token,))

    def _call(self, name, tokens, sheet):
        if not tokens or tokens.pop(0) != "(":
            raise ValueError("function without (")
        args = []
        if tokens and tokens[0] == ")":
            tokens.pop(0)
            return 0.0
        while True:
            args.append(self._argument(tokens, sheet))
            if not tokens:
                raise ValueError("function without )")
            separator = tokens.pop(0)
            if separator == ")":
                break
            if separator != ",":
                raise ValueError("bad argument separator")
        if name == "SUM":
            return float(sum(a for a in args))
        if name == "AVERAGE":
            return float(sum(a for a in args)) / len(args) if args else 0.0
        if name == "MIN":
            return min(args) if args else 0.0
        if name == "MAX":
            return max(args) if args else 0.0
        if name == "COUNT":
            return float(len(args))
        if name == "ABS":
            return abs(args[0])
        if name == "ROUND":
            digits = int(args[1]) if len(args) > 1 else 0
            return round(args[0], digits)
        raise ValueError("unsupported function %s" % name)

    def _argument(self, tokens, sheet):
        """A function argument: a range expands, anything else is an expression."""
        if tokens and isinstance(tokens[0], tuple) and tokens[0][0] == "range":
            _, payload = tokens.pop(0)
            return self._range_total(payload, sheet)
        return self._expression(tokens, sheet)

    def _range_total(self, payload, sheet):
        first, last = payload.split(":")
        first = first.replace("$", "").upper()
        last = last.replace("$", "").upper()
        start_col = column_index_from_string(re.sub(r"\d", "", first))
        end_col = column_index_from_string(re.sub(r"\d", "", last))
        start_row = int(re.sub(r"\D", "", first))
        end_row = int(re.sub(r"\D", "", last))
        total = 0.0
        for row in range(min(start_row, end_row), max(start_row, end_row) + 1):
            for column in range(min(start_col, end_col), max(start_col, end_col) + 1):
                coordinate = "%s%d" % (get_column_letter(column), row)
                raw = self.values.get(sheet, {}).get(coordinate)
                if _is_formula(raw):
                    # A formula inside the range must evaluate: skipping it would cache a total
                    # that leaves that cell out, which is a wrong number in a cell a reader
                    # trusts. Text is different - SUM ignores it, and a statement's «غير مذكور»
                    # is text.
                    total += self.cell(sheet, coordinate)
                elif _numbers_only(raw):
                    total += float(raw)
                else:
                    continue
        return total


UNAVAILABLE = "غير متاح"

ERRORS = re.compile(r"^#(VALUE!|DIV/0!|REF!|NAME\?|N/A|NUM!|NULL!)$", re.I)


def _is_error(value):
    return isinstance(value, str) and bool(ERRORS.match(value.strip()))


CELL_REF = re.compile(r"(?:'[^']+'|[A-Za-z\u0600-\u06FF0-9_]+)?!?\$?([A-Z]{1,3})\$?(\d+)")


def _referenced_cells(formula, own_sheet):
    """Every cell a formula names, as (sheet, coordinate) with the formula's own sheet as default."""
    found = set()
    for match in CELL_REF.finditer(formula):
        prefix = match.group(0).split("!")[0].rstrip("!") if "!" in match.group(0) else ""
        sheet = prefix.strip("'") if prefix else own_sheet
        found.add((sheet, "%s%s" % (match.group(1), match.group(2))))
    return found


def _no_errors(workbook, computed):
    """Names every cell whose formula cannot be computed, instead of writing a number for it.

    This used to write a number in every such cell: the formula was evaluated leniently - a cell
    holding a word counted as the zero the sheet implied - and when even that failed the cell
    became 0. That is how «فرق الرصيد الافتتاحي» came to read 428,350.75 on a file whose ledger
    states no opening balance: the word «غير مذكور» was read as zero, and the statement's opening
    balance was presented as a difference. A missing input must never resolve into a number.

    Two rules, and the second is the one that is easy to get wrong: a formula that names a cell
    holding «غير متاح» is unavailable too, whatever it computes. Excel's SUM ignores text, so a
    total over unavailable cells would otherwise read 0 - a number, and a wrong one. The pass
    repeats until nothing changes, so a cascade is followed wherever it goes.
    """
    named = {}
    named_count = 0

    def mark(sheet_title, coordinate):
        nonlocal named_count
        named.setdefault(sheet_title, []).append(coordinate)
        named_count += 1

    # Phase one: a cell that already carries an error value is not a number either.
    for sheet in workbook.worksheets:
        for row in sheet.iter_rows():
            for cell in row:
                if _is_error(cell.value):
                    cell.value = UNAVAILABLE
                    mark(sheet.title, cell.coordinate)

    # Phase two: formulas, to a fixpoint, because a formula can depend on one already marked.
    for _ in range(10):
        changed = False
        unavailable = {
            (sheet.title, cell.coordinate)
            for sheet in workbook.worksheets
            for row in sheet.iter_rows()
            for cell in row
            if cell.value == UNAVAILABLE
        }
        for sheet in workbook.worksheets:
            for row in sheet.iter_rows():
                for cell in row:
                    value = cell.value
                    if not _is_formula(value):
                        continue
                    if (sheet.title, cell.coordinate) in computed:
                        continue
                    if cell.coordinate in named.get(sheet.title, []):
                        continue
                    if _referenced_cells(value, sheet.title) & unavailable:
                        cell.value = UNAVAILABLE
                        mark(sheet.title, cell.coordinate)
                        changed = True
                        continue
                    number = None
                    try:
                        number = _Evaluator(workbook).formula(sheet.title, value)
                    except Exception:
                        number = None
                    if number is None:
                        cell.value = UNAVAILABLE
                        mark(sheet.title, cell.coordinate)
                        changed = True
                        continue
                    cell.value = _residue(number) if _residue(number) is not None else round(number, 2)
        if not changed:
            break

    for sheet in workbook.worksheets:
        cells = named.get(sheet.title)
        if not cells:
            continue
        row = sheet.max_row + 2
        sheet.cell(row=row, column=1, value=(
            "ملاحظة: الخلايا التالية لم يُستنتج لها رقم: %s. تحمل «%s» لأن الملف لا يحمل المدخل "
            "الذي تحتاجه، ولم يُوضع فيها صفر مكان قيمة غير مذكورة. راجعها قبل الاعتماد عليها."
            % ("، ".join(sorted(set(cells))), UNAVAILABLE)
        ))
    return named_count


def _evaluate_formulas(workbook):
    """A map from (sheet, coordinate) to the formula's value, for the ones that evaluate."""
    evaluator = _Evaluator(workbook)
    computed = {}
    for sheet in workbook.worksheets:
        for row in sheet.iter_rows():
            for cell in row:
                if not _is_formula(cell.value):
                    continue
                try:
                    computed[(sheet.title, cell.coordinate)] = evaluator.formula(sheet.title, cell.value)
                except Exception:
                    continue
    return computed


ARABIC = re.compile(r"[\u0600-\u06FF]")
# A Latin sign or a parenthesised sign in front of an Arabic label is what breaks the render:
# «(+) إيداعات في الطريق» comes out as «(+)إيداعاتفيلطريق», the words joined, in a PDF exported
# from a spreadsheet (measured, and the same label with the sign at the end renders cleanly).
# The sign is not removed, only moved to the end of the label, where it reads the same.
LEADING_SIGN = re.compile(r"^(\(\s*[+-]\s*\)|[+-])\s*")


def _fix_leading_sign(text):
    """The label with a leading Latin sign moved to its end, or None when it is not one."""
    if not isinstance(text, str) or not text:
        return None
    match = LEADING_SIGN.match(text)
    if not match:
        return None
    rest = text[match.end():]
    if not rest.strip() or not ARABIC.search(rest):
        return None
    return "%s %s" % (rest.strip(), match.group(1).replace(" ", ""))


def _labels(workbook):
    """Moves a leading sign out of the Arabic run of every label that starts with one."""
    moved = 0
    for sheet in workbook.worksheets:
        for row in sheet.iter_rows():
            for cell in row:
                fixed = _fix_leading_sign(cell.value)
                if fixed is None:
                    continue
                cell.value = fixed
                moved += 1
    return moved


def _round_and_format(workbook):
    """Rounds float residue and gives money columns a two-decimal format.

    A financial workbook's numbers are money: a count or a quantity is the exception, and it says
    so in its column header. Dates and percentages keep the format they came with.
    """
    rounded = 0
    formatted = 0
    for sheet in workbook.worksheets:
        counts = _count_columns(sheet)
        labels = _row_labels(sheet)
        for row in sheet.iter_rows():
            for cell in row:
                if cell.column in counts or _counts_row(labels.get(cell.row, "")):
                    # A count is not money: «أزواج مطابقة 200» is a number of pairs, and 200.00
                    # reads like an amount. It keeps a plain format.
                    if (
                        _numbers_only(cell.value)
                        and float(cell.value).is_integer()
                        and cell.number_format.startswith("#,##0.00")
                    ):
                        cell.number_format = "#,##0"
                        formatted += 1
                    continue
                value = cell.value
                if _is_formula(value):
                    # A formula's result is money as much as a written number is: the cell that
                    # showed 3063.37000000011 was a formula, and it carried General format too.
                    if (
                        cell.number_format in ("General", "")
                        and cell.column not in counts
                        and not _date_or_percent(cell.number_format)
                    ):
                        cell.number_format = MONEY_FORMAT
                        formatted += 1
                    continue
                if not _numbers_only(value):
                    continue
                fixed = _residue(value)
                if fixed is not None:
                    cell.value = fixed
                    rounded += 1
                if _date_or_percent(cell.number_format) or cell.column in counts:
                    continue
                if cell.number_format in ("General", "") or fixed is not None:
                    cell.number_format = MONEY_FORMAT
                    formatted += 1
    return rounded, formatted


COUNT_WORDS = (
    "عدد", "كمية", "الكمية", "رقم", "أزواج", "زوج", "مطابقة", "صفوف", "أسطر", "قيود", "حركات",
    # A sample size is a number of things, not money: the audit-support control matrix printed
    # «حجم العينة» as 4.00 and 60.00, which reads as an amount.
    "عينة", "عينات", "العينة", "وحدات", "وحدة", "قطع", "قطعة", "أصناف", "صنف", "بنود", "بند",
    "مستند", "مستندات", "فاتورة", "فواتير", "موظف", "موظفين", "عميل", "عملاء", "مورد", "موردين",
    "أيام", "أسابيع", "شهور", "أشهر", "سنوات", "ساعات", "معاملات", "اختبارات",
    "qty", "quantity", "count", "no.", "id", "sample", "samples", "units", "items", "lines",
    "entries", "records", "days", "weeks", "months", "years", "hours", "employees", "vendors",
    "invoices", "transactions", "controls", "postings",
)


def _row_labels(sheet):
    """The first text cell of each row, which is what names the number beside it."""
    labels = {}
    for row in sheet.iter_rows():
        for cell in row:
            if isinstance(cell.value, str) and cell.value.strip():
                labels[cell.row] = cell.value.strip().lower()
                break
    return labels


def _counts_row(label):
    return bool(label) and any(word in label for word in COUNT_WORDS)


def _count_columns(sheet):
    """The columns whose header says they hold a count rather than money."""
    out = set()
    for row in sheet.iter_rows(min_row=1, max_row=1):
        for cell in row:
            text = str(cell.value or "").strip().lower()
            if text and any(word in text for word in COUNT_WORDS):
                out.add(cell.column)
    return out


def _date_or_percent(number_format):
    text = (number_format or "").lower()
    if "%" in text:
        return True
    stripped = re.sub(r'"[^"]*"', "", text)
    stripped = re.sub(r"\[[^]]*]", "", stripped)
    letters = re.sub(r"[^a-z]", "", stripped)
    return any(letter in letters for letter in ("y", "d")) or "h" in letters or "s" in letters


def _cached_values(sheet_xml, values_by_coord, sheet_title):
    """Puts a computed result beside each formula, whatever shape the writer gave the cell.

    Every writer spells a cell slightly differently - attribute order, an empty `<v/>` left behind,
    a `t="str"` on the cell - so the cell is read as a whole element and its value appended after
    the formula, rather than matched against one expected spelling.
    """
    if not values_by_coord:
        return sheet_xml, 0
    written = 0
    pattern = re.compile(r"<c\b(?P<attrs>[^>]*?)>(?P<body>.*?)</c>", re.S)

    def replace(match):
        nonlocal written
        attrs = match.group("attrs")
        body = match.group("body")
        reference = re.search(r'\br="([A-Za-z]+\d+)"', attrs)
        if reference is None or "<f" not in body:
            return match.group(0)
        value = values_by_coord.get(reference.group(1).upper())
        if value is None:
            return match.group(0)
        cleaned = re.sub(r"<v\s*/>|<v>.*?</v>", "", body, flags=re.S)
        fixed = _residue(value)
        if fixed is not None:
            value = fixed
        text = ("%d" % value) if float(value).is_integer() else repr(float(value))
        written += 1
        return "<c %s>%s<v>%s</v></c>" % (attrs, cleaned, text)

    out = pattern.sub(replace, sheet_xml)
    return out, written


# A workpaper a client reads is in one language. The model writes the content in the language it
# was asked in and leaves the header row in English often enough that it has happened twice: the
# audit-support control matrix came out with «Testing Steps» and «Sample Size» over Arabic cells.
# The header is carried into the language the content is written in, and only the headers whose
# term is known are touched - a guessed translation is worse than an English word.
ARABIC_HEADERS = {
    "control id": "رقم الضابط",
    "control code": "رقم الضابط",
    "control_id": "رقم الضابط",
    "control_code": "رقم الضابط",
    "code": "الرمز",
    "description": "الوصف",
    "type": "النوع",
    "control type": "نوع الضابط",
    "frequency": "التكرار",
    "risk": "المخاطر",
    "risk level": "مستوى المخاطر",
    "confirmation": "التأكيد",
    "assertion": "التأكيد",
    "sample size": "حجم العينة",
    "testing steps": "خطوات الاختبار",
    "test steps": "خطوات الاختبار",
    "test procedure": "إجراء الاختبار",
    "test procedures": "إجراءات الاختبار",
    "phase": "المرحلة",
    "evidence expected": "الأدلة المتوقعة",
    "expected population": "حجم المجتمع المتوقع",
    "low risk sample": "عينة المخاطر المنخفضة",
    "moderate risk sample": "عينة المخاطر المتوسطة",
    "high risk sample": "عينة المخاطر المرتفعة",
    "standard steps": "الخطوات القياسية",
    "metric": "المؤشر",
    "value": "القيمة",
    "amount": "المبلغ",
    "date": "التاريخ",
    "account": "الحساب",
    "account name": "اسم الحساب",
    "debit": "مدين",
    "credit": "دائن",
    "balance": "الرصيد",
    "reference": "المرجع",
    "notes": "ملاحظات",
    "note": "ملاحظة",
    "status": "الحالة",
    "owner": "المسؤول",
    "due date": "تاريخ الاستحقاق",
    "category": "الفئة",
    "item": "البند",
    "line item": "البند",
    "quantity": "الكمية",
    "price": "السعر",
    "total": "الإجمالي",
    "period": "الفترة",
    "month": "الشهر",
    "year": "السنة",
    "department": "الإدارة",
    "variance": "الفرق",
    "comment": "التعليق",
    "comments": "التعليقات",
    "task": "المهمة",
    "tasks": "المهام",
    "responsible": "المسؤول",
    "deadline": "الموعد النهائي",
}
_ARABIC = re.compile(r"[\u0600-\u06FF]")


def _arabic_share(texts):
    if not texts:
        return 0.0
    arabic = sum(1 for text in texts if _ARABIC.search(text))
    return arabic / len(texts)


def _headers(workbook):
    """Carries a header row written in English into the language the cells below it are in."""
    changed = 0
    for sheet in workbook.worksheets:
        header = [cell for cell in next(sheet.iter_rows(min_row=1, max_row=1), []) if cell.value]
        if not header:
            continue
        body = [
            str(cell.value) for row in sheet.iter_rows(min_row=2)
            for cell in row if isinstance(cell.value, str) and cell.value.strip()
        ]
        if _arabic_share(body) < 0.5:
            continue
        for cell in header:
            text = str(cell.value).strip()
            if _ARABIC.search(text):
                continue
            key = text.lower().replace("_", " ").strip()
            arabic = ARABIC_HEADERS.get(key) or ARABIC_HEADERS.get(text.lower().strip())
            if arabic:
                cell.value = arabic
                changed += 1
    return changed


def _texts(row):
    """The short texts in a row, which is how a totals row or a note names itself."""
    out = []
    for cell in row:
        if isinstance(cell.value, str):
            text = cell.value.strip()
            if text and len(text) <= 40:
                out.append(text.lower())
    return out


def _is_total(texts):
    # Exactly the word, not a sentence containing it: «إجمالي الإيداعات» is a line of the
    # reconciliation, and painting every line that starts with إجمالي would colour the sheet.
    return any(text.strip(" :.\u061f") in TOTAL_WORDS for text in texts)


def _is_note(texts):
    return any(text.startswith(word) for text in texts for word in NOTE_WORDS)


def _has_number(row):
    return any(isinstance(cell.value, (int, float)) for cell in row)


def _workpaper_style(workbook):
    """The look the reference workbooks have, applied to whatever the model wrote.

    Every sheet reads right to left, the header row is the reference's navy with white bold text,
    a totals row and a review note are filled the way the reference fills them, an account code is
    text so a leading zero survives, and a sheet with a header is frozen under it. A file that is
    not shaped like a workpaper yet still looks like one, and the contract decides whether it is
    written at all.
    """
    from openpyxl.styles import Font, PatternFill
    changed = 0
    for sheet in workbook.worksheets:
        sheet.sheet_view.rightToLeft = True
        if sheet.max_row > 2 and not sheet.freeze_panes:
            sheet.freeze_panes = "A2"
            changed += 1
        header = [str(cell.value or "").strip().lower() for cell in next(sheet.iter_rows(min_row=1, max_row=1), [])]
        code_columns = {
            index + 1 for index, text in enumerate(header)
            if text and any(word in text for word in CODE_WORDS)
        }
        for row in sheet.iter_rows():
            texts = _texts(row)
            if not texts:
                continue
            if _is_total(texts) and _has_number(row):
                for cell in row:
                    cell.fill = PatternFill("solid", fgColor=TOTAL_FILL)
                    cell.font = Font(bold=True)
                changed += 1
            elif _is_note(texts):
                for cell in row:
                    cell.fill = PatternFill("solid", fgColor=NOTE_FILL)
                changed += 1
        for row in sheet.iter_rows(min_row=2):
            for cell in row:
                if cell.column in code_columns and cell.value is not None:
                    cell.number_format = "@"
                    if not isinstance(cell.value, str):
                        cell.value = str(cell.value)
                    changed += 1
    return changed


# A workpaper reads as a workpaper when every cell sits at the top of its row and a column of
# sentences is wide enough to be read as sentences. The audit-support control matrix rendered its
# sample sizes at the bottom of tall rows and its Arabic test steps as a dense block eight
# characters wide per line, which is the difference between a file a person nods at and one they
# send back.
TOP_ALIGNED = Alignment(vertical="top", wrap_text=True)
LINE_HEIGHT = 16.0
MAX_WIDTH = 60.0
WIDE_TEXT = 45


def _text_lines(text, width):
    """How many lines a wrapped cell needs at a column width, counted the way a reader sees it."""
    if not isinstance(text, str) or not text.strip():
        return 1
    # Arabic glyphs are wider than the Latin average a column width is counted in, so a header of
    # fourteen Arabic characters wraps at a width of twelve: counting it as one line left the
    # second line hanging outside the row.
    factor = 0.8 if _ARABIC.search(text) else 1.05
    per_line = max(8, int(width * factor))
    lines = 0
    for paragraph in text.split("\n"):
        lines += max(1, -(-len(paragraph) // per_line))
    return lines


def _layout(workbook):
    """Top-aligns every cell, widens a column of long text, and makes the row tall enough."""
    changed = 0
    for sheet in workbook.worksheets:
        merged = set()
        for span in sheet.merged_cells.ranges:
            for row in sheet.iter_rows(min_row=span.min_row, max_row=span.max_row,
                                       min_col=span.min_col, max_col=span.max_col):
                for cell in row:
                    merged.add(cell.coordinate)
        widest = {}
        for row in sheet.iter_rows():
            for cell in row:
                if cell.value is None:
                    continue
                if cell.coordinate in merged:
                    continue
                current = cell.alignment
                cell.alignment = Alignment(
                    horizontal=current.horizontal,
                    vertical="top",
                    wrap_text=True if isinstance(cell.value, str) and len(cell.value) > WIDE_TEXT
                    else current.wrap_text,
                    indent=current.indent,
                )
                changed += 1
                if isinstance(cell.value, str):
                    longest = max((len(line) for line in str(cell.value).split("\n")), default=0)
                    if longest > widest.get(cell.column, 0):
                        widest[cell.column] = longest
        # A header that does not fit its column is the first thing a reader sees cut in half, so a
        # header is given the width it needs before any data column is widened.
        for cell in next(sheet.iter_rows(min_row=1, max_row=1), []):
            if not isinstance(cell.value, str) or not cell.value.strip():
                continue
            letter = get_column_letter(cell.column)
            dimension = sheet.column_dimensions.get(letter)
            current = (dimension.width if dimension is not None else None) or 10
            needed_width = len(cell.value) * (1.1 if _ARABIC.search(cell.value) else 1.0)
            if needed_width > current:
                sheet.column_dimensions[letter].width = min(MAX_WIDTH, needed_width)
        for column, longest in widest.items():
            letter = get_column_letter(column)
            dimension = sheet.column_dimensions.get(letter)
            current = (dimension.width if dimension is not None else None) or 10
            if longest > WIDE_TEXT and current < min(MAX_WIDTH, longest * 0.55):
                sheet.column_dimensions[letter].width = min(MAX_WIDTH, max(current, longest * 0.55))
        for row in sheet.iter_rows():
            needed = 1
            for cell in row:
                if cell.coordinate in merged or not isinstance(cell.value, str):
                    continue
                letter = get_column_letter(cell.column)
                dimension = sheet.column_dimensions.get(letter)
                width = (dimension.width if dimension is not None else None) or 10
                needed = max(needed, _text_lines(cell.value, width))
            if needed > 1:
                current = sheet.row_dimensions[row[0].row].height or LINE_HEIGHT
                if needed * LINE_HEIGHT + 6 > current:
                    sheet.row_dimensions[row[0].row].height = min(240.0, needed * LINE_HEIGHT + 6)
    return changed



# A number written with more decimals than a two-decimal value needs, in a saved sheet part.
_SERIALIZED = re.compile(rb"(<v>)(-?\d+\.\d{3,})(</v>)")


def _clean_serialized_numbers(path):
    """Round the residue out of the numbers as they are written, not just as they are held.

    openpyxl serialises every float with sixteen significant digits, so a money cell of 613843.07
    lands in the file as 613843.0699999999. The cell's format still shows two decimals, which is
    why this survived: it is invisible in Excel and plain in every other reader. The rule is the
    one the rest of this module uses - a value within a millionth of a two-decimal number was
    rounded by binary arithmetic, anything further away was authored with its precision and stays.
    """
    cleaned = 0
    try:
        with zipfile.ZipFile(path) as archive:
            parts = [(item, archive.read(item.filename)) for item in archive.infolist()]
    except Exception:
        return 0

    def fix(match):
        nonlocal cleaned
        text = match.group(2).decode("ascii")
        try:
            value = float(text)
        except ValueError:
            return match.group(0)
        rounded = round(value, 2)
        # The residue and the money it stands for are the same double, so "rounded == value" is
        # true here and cannot be the test. What marks residue is the digits on disk: more of them
        # than a two-decimal number needs, within a millionth of one.
        if abs(value - rounded) > RESIDUE:
            return match.group(0)
        cleaned += 1
        out = ("%.2f" % rounded).rstrip("0").rstrip(".")
        return match.group(1) + out.encode("ascii") + match.group(3)

    handle, temporary = tempfile.mkstemp(suffix=".xlsx")
    os.close(handle)
    try:
        with zipfile.ZipFile(temporary, "w", zipfile.ZIP_DEFLATED) as out:
            for item, body in parts:
                if item.filename.startswith("xl/worksheets/sheet") and item.filename.endswith(".xml"):
                    body = _SERIALIZED.sub(fix, body)
                out.writestr(item, body)
        os.replace(temporary, path)
    except Exception:
        try:
            os.remove(temporary)
        except OSError:
            pass
        return 0
    return cleaned

def polish(path, keep_original=False):
    """Fixes residue, formats and cached formula values on an xlsx in place.

    Returns a small report; never raises, and never leaves a damaged file behind: the polished
    workbook is written to a temporary file and only replaces the original when it reopens.
    """
    report = {"ok": False, "rounded": 0, "formatted": 0, "formulas": 0, "cached": 0, "labels": 0, "errors_fixed": 0, "headers": 0, "styled": 0, "aligned": 0, "cleaned": 0, "reason": ""}
    if openpyxl is None:
        report["reason"] = "openpyxl is not available"
        return report
    if not path or not os.path.isfile(path) or not path.lower().endswith((".xlsx", ".xlsm")):
        report["reason"] = "not a workbook"
        return report
    try:
        workbook = openpyxl.load_workbook(path)
    except Exception as failure:
        report["reason"] = "unreadable: %s" % (failure,)
        return report
    try:
        computed = _evaluate_formulas(workbook)
        report["formulas"] = len(computed)
        report["labels"] = _labels(workbook)
        report["errors_fixed"] = _no_errors(workbook, computed)
        rounded, formatted = _round_and_format(workbook)
        report["rounded"] = rounded
        report["formatted"] = formatted
        report["headers"] = _headers(workbook)
        report["styled"] = _workpaper_style(workbook)
        report["aligned"] = _layout(workbook)
        workbook.calculation.fullCalcOnLoad = True
        handle, temporary = tempfile.mkstemp(suffix=".xlsx")
        os.close(handle)
        workbook.save(temporary)
        cached = _write_cached_values(temporary, computed, path, workbook)
        report["cached"] = cached
        # openpyxl writes a number with sixteen significant digits, so the value 613843.07 is
        # saved as 613843.0699999999. Excel shows the cell's format and nobody notices, but the
        # number in the file is not the money it stands for: every reader that takes the value
        # gets the residue, and a sum of them drifts. This is the same residue rule as
        # _round_and_format, applied where it survives - the digits on disk.
        report["cleaned"] = _clean_serialized_numbers(temporary)
        if cached == 0 and report["formulas"] > 0:
            sample = _formula_sample(path)
            report["reason"] = "no formula cell matched its sheet part; first formula cell: %s" % sample
        check = openpyxl.load_workbook(temporary, data_only=True)
        if check.sheetnames != workbook.sheetnames:
            raise ValueError("the polished workbook lost a sheet")
        os.replace(temporary, path)
        report["ok"] = True
        return report
    except Exception as failure:
        report["reason"] = "could not polish: %s" % (failure,)
        return report


def _formula_sample(path):
    """The first formula cell in the file, as it is written, for a report that has to explain itself."""
    try:
        with zipfile.ZipFile(path) as archive:
            for name in sorted(archive.namelist()):
                if not name.startswith("xl/worksheets/sheet"):
                    continue
                text = archive.read(name).decode("utf-8", errors="replace")
                index = text.find("<f")
                if index < 0:
                    continue
                return text[max(0, index - 120):index + 120].replace("\n", " ")
    except Exception as failure:
        return "unreadable: %s" % (failure,)
    return "none"


def _write_cached_values(path, computed, original, workbook=None):
    """Rewrites the workbook's sheet parts so each formula carries its value, and asks for a recalc."""
    if not computed:
        return 0
    by_sheet = {}
    for (sheet_title, coordinate), value in computed.items():
        by_sheet.setdefault(sheet_title, {})[coordinate.upper()] = value
    total = 0
    handle, temporary = tempfile.mkstemp(suffix=".xlsx")
    os.close(handle)
    with zipfile.ZipFile(path) as source:
        workbook_xml = source.read("xl/workbook.xml").decode("utf-8")
        sheet_files = _parts_by_sheet(source, workbook_xml, workbook)
        with zipfile.ZipFile(temporary, "w", zipfile.ZIP_DEFLATED) as target:
            for item in source.infolist():
                data = source.read(item.filename)
                title = sheet_files.get(item.filename)
                if title is not None:
                    text = data.decode("utf-8")
                    text, written = _cached_values(text, by_sheet.get(title, {}), title)
                    total += written
                    data = text.encode("utf-8")
                elif item.filename == "xl/workbook.xml":
                    text = data.decode("utf-8")
                    if "<calcPr" in text:
                        text = re.sub(r"<calcPr[^>]*/>", '<calcPr calcId="191029" fullCalcOnLoad="1"/>', text)
                    else:
                        text = text.replace("</workbook>", '<calcPr calcId="191029" fullCalcOnLoad="1"/></workbook>')
                    data = text.encode("utf-8")
                target.writestr(item, data)
    shutil.move(temporary, path)
    return total


def _parts_by_sheet(archive, workbook_xml, workbook=None):
    """Which archive member holds which sheet.

    The relationships are the correct answer and the numbering is the usual one, so both are
    tried: a writer that numbers its parts `sheet1.xml`, `sheet2.xml` in sheet order is what every
    library here does, and the relationship file is the fallback for one that does not.
    """
    parts = {}
    numbered = sorted(
        (name for name in archive.namelist() if re.match(r"^xl/worksheets/sheet\d+\.xml$", name)),
        key=lambda name: int(re.search(r"sheet(\d+)\.xml$", name).group(1)),
    )
    if workbook is not None and len(numbered) >= len(workbook.worksheets):
        for index, sheet in enumerate(workbook.worksheets):
            parts[numbered[index]] = sheet.title
        return parts
    parts = _sheet_files(archive, workbook_xml)
    if not parts and workbook is not None:
        for index, sheet in enumerate(workbook.worksheets):
            parts["xl/worksheets/sheet%d.xml" % (index + 1)] = sheet.title
    return parts


def _sheet_files(archive, workbook_xml):
    """Which part holds which sheet, by the sheet's own name."""
    parts = {}
    rels = archive.read("xl/_rels/workbook.xml.rels").decode("utf-8")
    targets = {}
    for element in re.findall(r"<Relationship\b[^>]*>", rels):
        identifier = re.search(r'Id="([^"]+)"', element)
        target = re.search(r'Target="([^"]+)"', element)
        if identifier and target:
            targets[identifier.group(1)] = target.group(1)
    for element in re.findall(r"<sheet\b[^>]*>", workbook_xml):
        name = re.search(r'name="([^"]*)"', element)
        identifier = re.search(r'r:id="([^"]+)"', element)
        if not name or not identifier:
            continue
        target = targets.get(identifier.group(1))
        if not target:
            continue
        target = target.lstrip("/")
        if not target.startswith("xl/"):
            target = "xl/" + target
        parts[target] = name.group(1).replace("&amp;", "&").replace("&quot;", '"')
    return parts


def main(argv):
    if len(argv) < 2:
        print(json.dumps({"ok": False, "reason": "no path"}))
        return 2
    print(json.dumps(polish(argv[1]), ensure_ascii=False))
    return 0


if __name__ == "__main__":
    import sys

    sys.exit(main(sys.argv))
