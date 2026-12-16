#!/usr/bin/env python3
"""Fail the verdict job when any test case in the collected reports failed.

The verdict job used to print a summary and nothing else: it read one shard's XML, called itself
green, and a run with eight failing tests reported success. A green CI that does not reflect a red
suite is worse than no CI, because it is quoted as evidence.

Exits 1 and prints the failing cases when there are any, 0 when the reports are clean. It also
exits 1 when it is handed no reports at all: nothing collected is not a pass.
"""
import glob
import sys
import xml.etree.ElementTree as ET

patterns = sys.argv[1:] or ["reports/**/TEST-*.xml"]
files = []
for pattern in patterns:
    files.extend(glob.glob(pattern, recursive=True))
files = sorted(set(files))

if not files:
    print("VERDICT: no report files were given, so this job cannot call the suite green")
    sys.exit(1)

bad = []
total = 0
skipped = 0
for path in files:
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as broken:
        print(f"VERDICT: {path} is not readable XML: {broken}")
        sys.exit(1)
    for case in root.iter("testcase"):
        total += 1
        verdicts = [child for child in case if child.tag in ("failure", "error")]
        if case.find("skipped") is not None:
            skipped += 1
        for child in verdicts:
            first = (child.text or "").strip().split("\n")[0][:200]
            bad.append((case.get("classname"), case.get("name"), child.tag, first))

print(f"VERDICT: {total} test case(s) in {len(files)} report file(s), {len(bad)} failed, {skipped} skipped")
for classname, name, kind, first in bad:
    print(f"VERDICT FAILED: {classname}::{name} ({kind}) {first}")
sys.exit(1 if bad else 0)
