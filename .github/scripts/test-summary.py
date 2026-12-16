#!/usr/bin/env python3
"""Turn JUnit XML into a readable GitHub job summary: suites, cases, counts, slowest tests."""
import glob
import os
import sys
import xml.etree.ElementTree as ET

LIMIT = 400  # rows printed per report before it says "and N more"


def collect(patterns):
    suites = []
    for pattern in patterns:
        for path in sorted(glob.glob(pattern, recursive=True)):
            try:
                root = ET.parse(path).getroot()
            except Exception:
                continue
            for suite in ([root] if root.tag == "testsuite" else root.findall("testsuite")):
                suites.append((path, suite))
    return suites


def authored_tests(source_dir):
    """How many @Test methods the sources declare, so a skipped class cannot hide."""
    count = 0
    for path in glob.glob(os.path.join(source_dir, "**", "*.kt"), recursive=True):
        with open(path, errors="ignore") as handle:
            for line in handle:
                if line.strip().startswith("@Test"):
                    count += 1
    return count


def main():
    args = sys.argv[1:]
    source_dir = None
    if "--guard-sources" in args:
        index = args.index("--guard-sources")
        source_dir = args[index + 1]
        args = args[:index] + args[index + 2:]
    label = args[0] if args else "tests"
    patterns = args[1:] or ["**/TEST-*.xml"]
    suites = collect(patterns)

    out = sys.stdout
    out.write(f"## {label}\n\n")
    if not suites:
        out.write("_No test results were produced._\n")
        if source_dir:
            out.write(f"\n❌ The sources declare {authored_tests(source_dir)} tests and none ran.\n")
            sys.exit(1)
        return

    total = failures = errors = skipped = 0
    rows = []
    cases = []
    for path, suite in suites:
        name = suite.get("name") or os.path.basename(path)
        t = int(suite.get("tests", 0) or 0)
        f = int(suite.get("failures", 0) or 0)
        e = int(suite.get("errors", 0) or 0)
        s = int(suite.get("skipped", 0) or 0)
        total += t
        failures += f
        errors += e
        skipped += s
        short = name.split(".")[-1]
        rows.append((short, t, f, e, s, suite.get("time", "")))
        for case in suite.findall("testcase"):
            cases.append(case)

    status = "✅ all green" if failures + errors == 0 else "❌ failing"
    out.write(f"**{status}** — {total} tests executed, {failures} failures, {errors} errors, {skipped} skipped "
              f"across {len(rows)} suites.\n\n")

    guard_failed = False
    if source_dir:
        authored = authored_tests(source_dir)
        out.write(f"**Executed vs authored:** {total} executed, {authored} declared with @Test in "
                  f"`{source_dir}`.\n\n")
        if total < authored:
            guard_failed = True
            out.write(f"❌ {authored - total} declared test(s) did not run. Selection has drifted: "
                      "a test class is compiled and silently skipped.\n\n")
        executed_classes = sorted({case.get("classname", "").split(".")[-1] for case in cases})
        out.write("<details><summary>Executed classes (" + str(len(executed_classes)) + ")</summary>\n\n")
        out.write(", ".join(executed_classes) + "\n\n</details>\n\n")

    out.write("| Suite | Tests | Failed | Errors | Skipped | Time (s) |\n")
    out.write("| --- | ---: | ---: | ---: | ---: | ---: |\n")
    for name, t, f, e, s, tm in rows:
        mark = "" if f + e == 0 else " ⚠️"
        out.write(f"| {name}{mark} | {t} | {f} | {e} | {s} | {tm} |\n")

    slow = []
    for case in cases:
        try:
            slow.append((float(case.get("time", 0) or 0), case.get("classname", ""), case.get("name", "")))
        except ValueError:
            continue
    slow.sort(reverse=True)
    if slow:
        out.write("\n**Slowest tests**\n\n| Test | Time (s) |\n| --- | ---: |\n")
        for tm, cls, nm in slow[:10]:
            out.write(f"| {cls.split('.')[-1]}.{nm} | {tm:.1f} |\n")

    # A skip is only honest when the run says what was not tested and why: a class that needs
    # github.com and found no route out of the emulator is named here, not hidden in a count.
    skipped_cases = [c for c in cases if c.find("skipped") is not None]
    if skipped_cases:
        out.write("\n**Skipped, and why**\n\n")
        for case in skipped_cases[:LIMIT]:
            node = case.find("skipped")
            message = (node.get("message") or "no reason given").strip().splitlines()
            out.write(f"- `{case.get('classname','').split('.')[-1]}.{case.get('name','')}` — "
                      f"{message[0][:300] if message else 'no reason given'}\n")

    bad = [c for c in cases if c.find("failure") is not None or c.find("error") is not None]
    if bad:
        out.write("\n**Failures**\n\n")
        for case in bad[:LIMIT]:
            node = case.find("failure") if case.find("failure") is not None else case.find("error")
            message = (node.get("message") or "").strip().splitlines()
            first = message[0] if message else "no message"
            out.write(f"- `{case.get('classname','').split('.')[-1]}.{case.get('name','')}` — {first[:300]}\n")
        if len(bad) > LIMIT:
            out.write(f"- and {len(bad) - LIMIT} more\n")

    if guard_failed:
        sys.exit(1)


if __name__ == "__main__":
    main()
