#!/usr/bin/env python3
"""Read a live run's own tool log and lay it out against what is known of Claude's run.

Input is the app's audit record, one JSON object per line, as LiveReconciliationTest writes it to
exports/live-steps.jsonl. Output is one row per call in order, each marked with the job it belongs
to, then the totals per job, then the facts that can be compared without a step list.

Every call is classified by what it actually did: the tool name and its arguments. Anything that
does not match a rule is printed as unclassified rather than guessed into a bucket, because a
bucket that swallows the wrong calls is how a run looks tidier than it was.
"""
import json
import sys

# Claude's side, from the recorded totals and the workbook itself.
CLAUDE = {
    "executions": 12,
    "seconds": 200,          # 3m20s
    "sheets": 4,
    "bytes": 95911,
    "closing_difference": 0.38,
    "one_to_one_matches": 273,
    "one_to_one_of": 314,
    "merged_rows": 640,
}

# Our merged count, and why it differs: Claude's 640 came from a table that dropped 29
# early-September rows; the union of both documents is the only complete figure.
OURS_MERGED_ROWS = 669

JOBS = [
    ("read the three files", ("read_file", "read_files", "open_file", "list_files", "reconcile_files", "read_doc")),
    ("reconcile", ("reconcile", "match", "merge", "compute", "calculate")),
    ("build the sheet", ("write_file", "write_xlsx", "create_file", "workbook", "openpyxl", "save")),
    ("verify", ("verify", "check", "read_back", "inspect")),
]


def classify(entry):
    tool = (entry.get("tool") or "").lower()
    args = (entry.get("args") or "").lower()
    for job, words in JOBS:
        for w in words:
            if w in tool:
                return job
    # run_python does whatever its script does, so the script decides the job.
    for job, words in JOBS:
        for w in words:
            if w in args:
                return job
    return "unclassified"


def main(path):
    calls = []
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if line:
                calls.append(json.loads(line))
    calls.sort(key=lambda e: e.get("at", 0))

    print(f"calls: {len(calls)}   wall: {(calls[-1]['at'] - calls[0]['at']) / 1000:.0f}s" if calls else "no calls")
    print()
    print(f"{'#':>3}  {'job':<22} {'tool':<18} {'ms':>7} {'dec':<6} {'err':<5} args")
    totals = {}
    for i, e in enumerate(calls, 1):
        job = classify(e)
        totals[job] = totals.get(job, 0) + 1
        args = (e.get("args") or "").replace("\n", " ")[:110]
        print(f"{i:>3}  {job:<22} {(e.get('tool') or '')[:18]:<18} {e.get('ms', 0):>7} "
              f"{(e.get('decision') or '')[:5]:<6} {str(e.get('error'))[:5]:<5} {args}")
    print()
    print("calls per job:")
    for job, n in sorted(totals.items(), key=lambda kv: -kv[1]):
        print(f"  {job:<22} {n}")
    print()
    print("against Claude:")
    print(f"  calls        ours {len(calls):>4}   Claude {CLAUDE['executions']}")
    if calls:
        print(f"  seconds      ours {(calls[-1]['at'] - calls[0]['at']) / 1000:>7.0f}   Claude {CLAUDE['seconds']}")
    print(f"  merged rows  ours {OURS_MERGED_ROWS:>4}   Claude {CLAUDE['merged_rows']}   "
          f"(Claude's table dropped 29 early-September rows; the union is the complete figure)")
    print(f"  matches      ours   ?   Claude {CLAUDE['one_to_one_matches']}/{CLAUDE['one_to_one_of']}")
    print(f"  sheets       ours   ?   Claude {CLAUDE['sheets']}")
    print(f"  bytes        ours   ?   Claude {CLAUDE['bytes']}")
    print(f"  closing diff ours   ?   Claude {CLAUDE['closing_difference']}")


if __name__ == "__main__":
    main(sys.argv[1])
