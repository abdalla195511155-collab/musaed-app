#!/usr/bin/env python3
"""Independent Excel formula check for the generated, single-statement Finance device fixture.

Usage: verify-finance-device-workbook.py WORKBOOK.xlsx
Requires LibreOffice and openpyxl. Reads only a temporary copy of the supplied workbook.
"""
import pathlib
import subprocess
import sys
import tempfile
from decimal import Decimal
from openpyxl import load_workbook


def main(path):
    # Control totals calculated independently from the fixture GL's debit/credit columns
    # and the generated September movement list, rather than the app's reconcile result.
    expected = {
        'B5': '862145.98', 'B6': '609437.85', 'B7': '-855971.41',
        'B8': '615612.42', 'B9': '615612.42', 'B10': '0.00',
        'B16': '900000.00', 'B17': '324971.29', 'B18': '-378576.49',
        'B19': '846394.80', 'B22': '-37854.02', 'B23': '-192928.36',
        'B24': '615612.42', 'B26': '0.00', 'B29': '74.00',
        'B30': '360.00', 'B31': '240.00',
    }
    source = pathlib.Path(path).resolve()
    original = load_workbook(source)
    assert original.sheetnames == ['التسوية البنكية', 'دفتر الأستاذ', 'كشف البنك', 'المطابقة اليومية']
    summary, ledger, bank, _ = original.worksheets
    assert (ledger.max_row, bank.max_row) == (315, 601)
    assert len(summary.merged_cells.ranges) == 6
    for cell in ('B8','B10','B17','B18','B19','B22','B23','B24','B26'):
        assert summary[cell].data_type == 'f', f'{cell} is not an Excel formula'
    with tempfile.TemporaryDirectory() as folder:
        root = pathlib.Path(folder)
        subprocess.run(['libreoffice', f'-env:UserInstallation={root.joinpath("profile").as_uri()}',
                        '--headless', '--convert-to', 'xlsx', '--outdir', folder, str(source)],
                       check=True, timeout=60)
        evaluated = load_workbook(root / source.name, data_only=True).worksheets[0]
        for cell, want in expected.items():
            value = evaluated[cell].value
            assert isinstance(value, (float, int)), f'{cell}: expected a number, got {value!r}'
            got = Decimal(str(value)).quantize(Decimal('0.01'))
            assert got == Decimal(want), f'{cell}: recalculated {got}; expected {want}'
            print(f'{cell} = {got}')
    print('Finance fixture: workbook structure, ledger controls and independent formula recalculation passed.')


if __name__ == '__main__':
    main(sys.argv[1])
