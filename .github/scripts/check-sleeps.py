#!/usr/bin/env python3
"""A device test may not guess how long something takes.

Every fixed sleep in the device tests is a guess, and a guess that is too short fails a run that
had nothing wrong with it while a guess that is too long slows every run. The class has already
cost four runs here, so the rule is mechanical: the only sleep allowed is the poll interval inside
UiTest.pollPause, whose callers all sit in loops with deadlines of their own. A test that waits for
a state uses awaitTrue, which fails with a sentence naming what never happened.

Two exceptions, both named here rather than found by reading:
  * UiTest.pollPause itself;
  * WorkbookResponsivenessTest, where the sleep is the work being interrupted, not a wait.

Run: python3 .github/scripts/check-sleeps.py
"""

import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
TESTS = os.path.join(ROOT, "app", "src", "androidTest", "java", "dev", "musaed", "app")

ALLOWED = {
    "UiTest.kt": 1,                # the helper's own body
    "WorkbookResponsivenessTest.kt": 1,  # the work the stop button interrupts
    # Not a UiTest subclass, so it cannot reach pollPause; its sleep sits in a loop with a deadline.
    "ScanIngestTest.kt": 1,
}


def main():
    problems = []
    for name in sorted(os.listdir(TESTS)):
        if not name.endswith(".kt"):
            continue
        path = os.path.join(TESTS, name)
        with open(path, encoding="utf-8") as handle:
            lines = handle.readlines()
        found = [i + 1 for i, line in enumerate(lines) if "Thread.sleep(" in line]
        allowed = ALLOWED.get(name, 0)
        if len(found) > allowed:
            for line_number in found[allowed:]:
                problems.append(
                    "%s:%d has a bare Thread.sleep; use awaitTrue for a state, or pollPause inside "
                    "a loop with a deadline" % (name, line_number)
                )
    if problems:
        for problem in problems:
            print("FAIL %s" % problem)
        return 1
    print("sleeps: only the poll interval and the interrupted work are left")
    return 0


if __name__ == "__main__":
    sys.exit(main())
