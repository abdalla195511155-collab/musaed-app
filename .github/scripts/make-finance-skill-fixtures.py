#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Synthetic finance fixtures for the eight finance skills, plus the ground truth for each.

Nothing here comes from the user's real books. Every number is generated with a fixed seed so the
run can be repeated and the ground truth re-derived.
"""
import json, os, random, datetime as dt
from openpyxl import Workbook
from openpyxl.styles import Font, Alignment
from openpyxl.utils import get_column_letter

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.environ.get("FINANCE_FIXTURE_OUT") or os.path.join(REPO, "app/src/androidTest/assets/finance")
os.makedirs(OUT, exist_ok=True)
random.seed(20261216)

MONEY = '#,##0.00'


def sheet(wb, title, headers, rows, widths=None):
    ws = wb.active
    ws.title = title
    ws.sheet_view.rightToLeft = True
    ws.append(headers)
    for c in range(1, len(headers) + 1):
        ws.cell(row=1, column=c).font = Font(bold=True)
        ws.cell(row=1, column=c).alignment = Alignment(horizontal="center")
    for r in rows:
        ws.append(r)
    for i, h in enumerate(headers, start=1):
        ws.column_dimensions[get_column_letter(i)].width = (widths or {}).get(i, max(12, len(str(h)) + 4))
    return ws


def money_columns(ws, cols, first=2):
    for c in cols:
        for row in range(first, ws.max_row + 1):
            ws.cell(row=row, column=c).number_format = MONEY


# ---------------------------------------------------------------- 1. reconciliation
GL_ACCOUNT = "1020 البنك الأهلي"
gl_rows, stmt_rows = [], []
used_gl = set()          # (amount, date) taken
used_stmt = set()


def sep_day(d):
    return dt.date(2026, 9, d)


def free(amount, day, taken):
    for delta in range(-2, 3):
        d = sep_day(day) + dt.timedelta(days=delta)
        if (amount, d) in taken:
            return False
    return True


# 200 pairs: the same movement in both books, the bank up to two days later.
pairs = []
entry_no = 4100
for i in range(200):
    day = random.randint(1, 27)
    amount = round(random.uniform(75, 24500), 2)
    tries = 0
    while not free(amount, day, used_gl) and tries < 200:
        amount = round(random.uniform(75, 24500), 2)
        tries += 1
    gd = sep_day(day)
    sd = gd + dt.timedelta(days=random.randint(0, 2))
    side = "debit" if random.random() < 0.5 else "credit"
    desc = random.choice([
        "تحويل مورد", "سداد فاتورة", "إيداع عميل", "مصروف تشغيل", "سحب نقدي",
        "دفعة إيجار", "شراء مستلزمات", "تحصيل شيك",
    ])
    pairs.append((gd, sd, amount, side, desc))
    used_gl.add((amount, gd))
    used_stmt.add((amount, sd))

for idx, (gd, sd, amount, side, desc) in enumerate(pairs, start=1):
    entry_no += 1
    gl_rows.append([
        gd.isoformat(), f"JE-{entry_no}", GL_ACCOUNT, f"{desc} - {idx}",
        amount if side == "debit" else None, amount if side == "credit" else None,
    ])
    # The same movement, seen from the other book. A payment leaves the bank on the statement's
    # debit side and leaves the bank account on the ledger's credit side; writing the same side in
    # both files is how the fixture pair came to share no signed amount at all, so the reconciliation
    # skill was asked to match two books that could never agree.
    stmt_rows.append([
        sd.isoformat(), f"BNK-{90000 + idx}", f"{desc} - {idx}",
        amount if side == "credit" else None, amount if side == "debit" else None,
    ])

# 100 movements the books have and the bank has not: unpresented cheques, charges booked twice.
gl_only = []
for i in range(100):
    day = random.randint(1, 28)
    amount = round(random.uniform(90, 18000), 2)
    tries = 0
    while not free(amount, day, used_stmt) and tries < 300:
        amount = round(random.uniform(90, 18000), 2)
        tries += 1
    d = sep_day(day)
    side = "debit" if random.random() < 0.5 else "credit"
    desc = random.choice(["شيك لم يصرف", "تحويل معلق", "عمولة بنك", "شيك برسم التحصيل"])
    used_stmt.add((amount, d))
    entry_no += 1
    gl_only.append((d, amount, side))
    gl_rows.append([
        d.isoformat(), f"JE-{entry_no}", GL_ACCOUNT, f"{desc} - {i + 1}",
        amount if side == "debit" else None, amount if side == "credit" else None,
    ])

# 20 movements only the bank has: fees and interest the books have not booked yet.
stmt_only = []
for i in range(20):
    day = random.randint(1, 28)
    amount = round(random.uniform(15, 3200), 2)
    tries = 0
    while not free(amount, day, used_gl) and tries < 300:
        amount = round(random.uniform(15, 3200), 2)
        tries += 1
    d = sep_day(day)
    side = "debit" if random.random() < 0.5 else "credit"
    desc = random.choice(["عمولة إدارة حساب", "فوائد دائنة", "مصاريف تحويل", "رسوم رسائل"])
    used_gl.add((amount, d))
    stmt_only.append((d, amount, side))
    stmt_rows.append([
        d.isoformat(), f"BNK-{95000 + i}", f"{desc} - {i + 1}",
        amount if side == "debit" else None, amount if side == "credit" else None,
    ])

# statement carries a running balance, as a real one does
stmt_rows.sort(key=lambda r: (r[0], r[1]))
opening = 428350.75
balance = opening
for r in stmt_rows:
    # On a bank statement a debit is money out, so the running balance falls by it. The column
    # order in this file is the order a statement prints, and the balance is computed from that
    # order: reading it the other way is what made the statement's chain disagree with itself.
    debit = r[3] or 0
    credit = r[4] or 0
    balance = round(balance - debit + credit, 2)
    r.append(balance)

gl_rows.sort(key=lambda r: (r[0], r[1]))

wb = Workbook()
sheet(wb, "دفتر الأستاذ", ["التاريخ", "رقم القيد", "الحساب", "البيان", "مدين", "دائن"], gl_rows,
      {1: 12, 2: 12, 3: 22, 4: 30, 5: 14, 6: 14})
money_columns(wb.active, [5, 6])
wb.save(f"{OUT}/f1-gl.xlsx")

wb = Workbook()
# The opening balance is the first row of the table, where a statement prints it. It used to be
# appended under the movements, and the reader only takes an undated balance row before any
# movement: the workbook then said «الرصيد الافتتاحي: غير مذكور» about a statement that states it,
# and its own closing-difference formula read a word.
sheet(wb, "كشف الحساب", ["التاريخ", "المرجع", "البيان", "مدين", "دائن", "الرصيد"],
      [["الرصيد الافتتاحي", None, None, None, None, opening]] + stmt_rows,
      {1: 14, 2: 14, 3: 30, 4: 14, 5: 14, 6: 16})
money_columns(wb.active, [4, 5, 6])
wb.save(f"{OUT}/f2-bank.xlsx")


def match(gl, st):
    """The rule in the prompt: same amount to the piastre, dates within two days, one to one."""
    gl_left = [(i, d, a, s) for i, (d, a, s) in enumerate(gl)]
    st_left = [(i, d, a, s) for i, (d, a, s) in enumerate(st)]
    matched = []
    st_left.sort(key=lambda x: (x[2], x[1]))
    for si, sd, sa, ss in st_left:
        best = None
        for gi, gd, ga, gs in gl_left:
            if abs(ga - sa) > 0.004:
                continue
            if abs((gd - sd).days) > 2:
                continue
            diff = abs((gd - sd).days)
            if best is None or diff < best[0]:
                best = (diff, gi, gd, ga, gs)
        if best is not None:
            matched.append((si, best[1], sa))
            gl_left = [g for g in gl_left if g[0] != best[1]]
    matched_st = {m[0] for m in matched}
    matched_gl = {m[1] for m in matched}
    return {
        "matched": len(matched),
        "gl_only": len(gl) - len(matched_gl),
        "statement_only": len(st) - len(matched_st),
        "matched_amount_total": round(sum(m[2] for m in matched), 2),
        "gl_debit_total": round(sum(a for d, a, s in gl if s == "debit"), 2),
        "gl_credit_total": round(sum(a for d, a, s in gl if s == "credit"), 2),
        "statement_debit_total": round(sum((r[3] or 0) for r in stmt_rows), 2),
        "statement_credit_total": round(sum((r[4] or 0) for r in stmt_rows), 2),
        "gl_rows": len(gl),
        "statement_rows": len(st),
        "unmatched_statement_amount_total": round(
            sum(a for i, (d, a, s) in enumerate(st) if i not in matched_st), 2),
        "unmatched_gl_amount_total": round(
            sum(a for i, (d, a, s) in enumerate(gl) if i not in matched_gl), 2),
    }


# The lists in the shape the matcher wants, signed the way the two books print them: money in is a
# debit on the bank account and a credit on the statement, money out is the other way round. The
# matcher compares signed amounts, so a pair only counts when both books agree on the direction.
gl_all = []
for r in gl_rows:
    d = dt.date.fromisoformat(r[0])
    amount = float(r[4]) if r[4] is not None else -float(r[5])
    gl_all.append((d, amount, "debit" if r[4] is not None else "credit"))
st_all = []
for r in stmt_rows:
    if not r[0]:
        continue
    d = dt.date.fromisoformat(r[0])
    amount = -float(r[3]) if r[3] is not None else float(r[4])
    st_all.append((d, amount, "debit" if r[3] is not None else "credit"))
gt_recon = match(gl_all, st_all)
gt_recon["opening_balance"] = opening
gt_recon["closing_balance"] = stmt_rows[-1][5] if stmt_rows else None

# ---------------------------------------------------------------- 2. journal-entry (prepaid rent)
rent_total = 540000.00
rent_months = 12
rent_monthly = round(rent_total / rent_months, 2)
wb = Workbook()
sheet(wb, "الإيجار المدفوع مقدماً",
      ["العقد", "من", "إلى", "الإجمالي المدفوع", "عدد الشهور", "الحساب", "ملاحظة"],
      [["عقد إيجار المستودع - الرياض", "2026-01-01", "2026-12-31", rent_total, rent_months,
        "1305 إيجار مدفوع مقدماً", "مدفوع بالكامل في 2026-01-01، يستهلك على أقساط شهرية متساوية"]],
      {1: 30, 2: 12, 3: 12, 4: 18, 5: 10, 6: 24, 7: 46})
money_columns(wb.active, [4])
wb.save(f"{OUT}/f3-rent.xlsx")
gt_rent = {
    "monthly": rent_monthly,
    "debit_account": "مصروف إيجار",
    "credit_account": "إيجار مدفوع مقدماً",
    "debit_total": rent_monthly,
    "credit_total": rent_monthly,
    "prepaid_remaining_after_sep": round(rent_total - rent_monthly * 9, 2),
    "months_consumed_through_sep": 9,
}

# ---------------------------------------------------------------- 3. journal-entry-prep (depreciation)
assets = [
    ("FA-001", "مبنى الإدارة", "2024-01-01", 1200000.00, 200000.00, 240),
    ("FA-002", "سيارات التوزيع", "2025-06-01", 180000.00, 30000.00, 60),
    ("FA-003", "حاسبات وسيرفرات", "2026-09-15", 96000.00, 6000.00, 36),
    ("FA-004", "معدات مستودع", "2026-10-01", 240000.00, 0.00, 120),
    ("FA-005", "أثاث المكاتب", "2025-03-01", 72000.00, 12000.00, 120),
    ("FA-006", "تراخيص برامج", "2026-02-01", 60000.00, 0.00, 36),
]
rows = []
dep_by_asset = {}
for code, name, start, cost, salvage, life in assets:
    monthly = round((cost - salvage) / life, 2)
    start_d = dt.date.fromisoformat(start)
    # policy in the prompt: a full month when in service on or before the 15th, else from next month
    first_month = start_d.replace(day=1) if start_d.day <= 15 else (start_d.replace(day=1) + dt.timedelta(days=32)).replace(day=1)
    in_service = first_month <= dt.date(2026, 9, 1)
    dep_by_asset[code] = {"monthly": monthly, "in_september": in_service, "first_month": first_month.isoformat()}
    rows.append([code, name, start, cost, salvage, life, "القسط الثابت", monthly])
wb = Workbook()
sheet(wb, "سجل الأصول الثابتة",
      ["الكود", "الأصل", "تاريخ التشغيل", "التكلفة", "قيمة الإنقاذ", "العمر (شهور)", "الطريقة", "الإهلاك الشهري"],
      rows, {1: 10, 2: 24, 3: 14, 4: 14, 5: 14, 6: 12, 7: 14, 8: 16})
money_columns(wb.active, [4, 5, 8])
wb.save(f"{OUT}/f4-assets.xlsx")
gt_dep = {
    "per_asset": dep_by_asset,
    "september_total": round(sum(v["monthly"] for v in dep_by_asset.values() if v["in_september"]), 2),
    "excluded": [c for c, v in dep_by_asset.items() if not v["in_september"]],
}

# ---------------------------------------------------------------- 4. close-management (team + inputs)
team = [
    ["أحمد المصري", "محاسب أول", "البنوك والاستحقاقات"],
    ["سارة القحطاني", "محاسب", "الموردين والمصروفات"],
    ["خالد العتيبي", "مراجع داخلي", "مراجعة القيود والضوابط"],
    ["منى الحربي", "مدير مالي", "اعتماد القوائم والتقرير"],
    ["فهد الزهراني", "أمين مخزن", "الجرد والتسويات"],
]
wb = Workbook()
sheet(wb, "فريق الإغلاق", ["الاسم", "الدور", "المسؤولية"], team, {1: 20, 2: 18, 3: 28})
wb.save(f"{OUT}/f5-team.xlsx")

# ---------------------------------------------------------------- 5. financial statements (trial balance)
tb = [
    ("4100", "إيرادات المبيعات", 0.00, 812500.00, 0.00, 905300.00),
    ("4200", "إيرادات خدمات", 0.00, 122000.00, 0.00, 131400.00),
    ("5100", "تكلفة المبيعات", 498200.00, 0.00, 553800.00, 0.00),
    ("6100", "مصاريف بيع وتوزيع", 74300.00, 0.00, 78950.00, 0.00),
    ("6200", "مصاريف إدارية وعمومية", 131900.00, 0.00, 138200.00, 0.00),
    ("6300", "إهلاك", 21500.00, 0.00, 23400.00, 0.00),
    ("7000", "فوائد وأعباء مالية", 4200.00, 0.00, 3950.00, 0.00),
]
rows = [[c, n, ad, ac, sd, sc] for c, n, ad, ac, sd, sc in tb]
wb = Workbook()
sheet(wb, "ميزان المراجعة", ["الحساب", "الاسم", "مدين أغسطس", "دائن أغسطس", "مدين سبتمبر", "دائن سبتمبر"],
      rows, {1: 10, 2: 26, 3: 14, 4: 14, 5: 14, 6: 14})
money_columns(wb.active, [3, 4, 5, 6])


def income(month_index):
    rev = sum(r[3] if month_index == 0 else r[5] for r in tb if r[0].startswith("4"))
    cogs = sum(r[2] if month_index == 0 else r[4] for r in tb if r[0].startswith("51"))
    opex = sum((r[2] if month_index == 0 else r[4]) for r in tb if r[0].startswith("6"))
    interest = sum(r[2] if month_index == 0 else r[4] for r in tb if r[0].startswith("7"))
    return {"revenue": round(rev, 2), "cogs": round(cogs, 2), "gross_profit": round(rev - cogs, 2),
            "opex": round(opex, 2), "operating_income": round(rev - cogs - opex, 2),
            "interest": round(interest, 2), "net_income": round(rev - cogs - opex - interest, 2)}


wb.save(f"{OUT}/f6-tb.xlsx")
gt_fs = {"aug": income(0), "sep": income(1)}
gt_fs["sep_vs_aug_net_income_change"] = round(gt_fs["sep"]["net_income"] - gt_fs["aug"]["net_income"], 2)

# ---------------------------------------------------------------- 6. variance analysis (price/volume)
products = [
    ("P-100", "عبوات مياه 600 مل", 3.25, 120000, 3.40, 112500),
    ("P-200", "عبوات مياه 1.5 لتر", 4.10, 80000, 3.95, 86200),
    ("P-300", "جالون 5 لتر", 12.50, 24000, 13.20, 21500),
]
rows = [[p, n, bp, bv, ap, av] for p, n, bp, bv, ap, av in products]
wb = Workbook()
sheet(wb, "الموازنة مقابل الفعلي",
      ["الكود", "المنتج", "سعر الموازنة", "كمية الموازنة", "السعر الفعلي", "الكمية الفعلية"],
      rows, {1: 10, 2: 26, 3: 14, 4: 14, 5: 14, 6: 14})
money_columns(wb.active, [3, 5])
wb.save(f"{OUT}/f7-budget.xlsx")
gt_var = {"lines": []}
tot_price = tot_volume = 0.0
for p, n, bp, bv, ap, av in products:
    price_effect = round((ap - bp) * av, 2)
    volume_effect = round((av - bv) * bp, 2)
    total = round(ap * av - bp * bv, 2)
    tot_price += price_effect
    tot_volume += volume_effect
    gt_var["lines"].append({"code": p, "budget": round(bp * bv, 2), "actual": round(ap * av, 2),
                            "price_effect": price_effect, "volume_effect": volume_effect,
                            "total_variance": total})
gt_var["total_price_effect"] = round(tot_price, 2)
gt_var["total_volume_effect"] = round(tot_volume, 2)
gt_var["total_variance"] = round(sum(l["total_variance"] for l in gt_var["lines"]), 2)

# ---------------------------------------------------------------- 7. audit-support (controls)
controls = [
    ["C-01", "مراجعة وتسوية حساب البنك شهرياً واعتماد المدير المالي", "يدوي", "شهري", "عالي", "الوجود"],
    ["C-02", "مطابقة أمر الشراء مع فاتورة المورد قبل الصرف (ثلاثي المطابقة)", "يعتمد على النظام", "لكل معاملة", "عالي", "الدقة"],
    ["C-03", "اعتماد القيود اليدوية فوق 50,000 ريال من مدير مالي مستقل", "يدوي", "لكل معاملة", "عالي", "الدقة"],
    ["C-04", "احتساب الإهلاك آلياً من نظام الأصول", "آلي", "شهري", "متوسط", "التقييم"],
    ["C-05", "مراجعة صلاحيات الوصول للنظام المالي ربع سنوياً", "يعتمد على النظام", "ربع سنوي", "عالي", "الحقوق والالتزامات"],
    ["C-06", "جرد المخزون الفعلي ومطابقته مع السجلات", "يدوي", "سنوي", "متوسط", "الوجود"],
]
wb = Workbook()
sheet(wb, "الضوابط", ["الكود", "وصف الضابط", "النوع", "التكرار", "المخاطر", "التأكيد"],
      controls, {1: 10, 2: 56, 3: 16, 4: 12, 5: 10, 6: 18})
wb.save(f"{OUT}/f8-controls.xlsx")
gt_sox = {
    "controls": [{"code": c[0], "frequency": c[3], "risk": c[4]} for c in controls],
    # audit-support's own table: annual 1, quarterly 2, monthly 2-4, per-transaction small 20-40
    "expected_sample_range": {
        "C-01": [2, 4], "C-02": [20, 40], "C-03": [20, 40],
        "C-04": [2, 4], "C-05": [2, 2], "C-06": [1, 1],
    },
}

# ---------------------------------------------------------------- 8. sox-testing (JE population)
jes = []
je_no = 7000
for i in range(200):
    je_no += 1
    day = random.randint(1, 30)
    manual = random.random() < 0.4
    amount = round(random.uniform(500, 480000), 2)
    preparer = random.choice(["أحمد المصري", "سارة القحطاني", "فهد الزهراني", "منى الحربي"])
    approver = "منى الحربي" if manual and amount > 50000 else ("خالد العتيبي" if manual else "النظام")
    jes.append([f"JE-{je_no}", dt.date(2026, 9, day).isoformat(), "يدوي" if manual else "آلي",
                amount, preparer, approver, random.choice(["استحقاق", "تسوية", "إعادة تصنيف", "إقفال"])])
jes.sort(key=lambda r: r[1])
wb = Workbook()
sheet(wb, "القيود", ["رقم القيد", "التاريخ", "النوع", "المبلغ", "المُعد", "المعتمد", "البيان"],
      jes, {1: 12, 2: 12, 3: 10, 4: 14, 5: 18, 6: 18, 7: 14})
money_columns(wb.active, [4])
wb.save(f"{OUT}/f9-jes.xlsx")
manual_rows = [r for r in jes if r[2] == "يدوي"]
top10 = sorted(manual_rows, key=lambda r: -r[3])[:10]
gt_je = {
    "population": len(jes),
    "manual_count": len(manual_rows),
    "manual_total": round(sum(r[3] for r in manual_rows), 2),
    "top10_ids": [r[0] for r in top10],
    "top10_amounts": [r[3] for r in top10],
    "sample_size_required": 25,
}

gt = {
    "generated_at": "2026-12-16",
    "seed": 20261216,
    "reconciliation": gt_recon,
    "journal_entry": gt_rent,
    "journal_entry_prep": gt_dep,
    "financial_statements": gt_fs,
    "variance_analysis": gt_var,
    "audit_support": gt_sox,
    "sox_testing": gt_je,
}
with open(os.environ.get("FINANCE_GROUND_TRUTH") or "/tmp/ground_truth.json", "w", encoding="utf-8") as f:
    json.dump(gt, f, ensure_ascii=False, indent=2)
print(json.dumps(gt, ensure_ascii=False, indent=2)[:3000])
print("---")
for name in sorted(os.listdir(OUT)):
    print(name, os.path.getsize(os.path.join(OUT, name)))
