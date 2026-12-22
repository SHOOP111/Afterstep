"""Report both Gradle suites on GitHub and fail closed when tests were omitted."""

import os
from pathlib import Path
import xml.etree.ElementTree as ET


report = ["## Afterstep verification", "", "| Suite | Tests | Failures | Errors | Skipped |", "|---|---:|---:|---:|---:|"]
failed = False
for suite in ("test", "smokeTest"):
    cases = [case for file in Path("build/test-results", suite).glob("TEST-*.xml")
             for case in ET.parse(file).iter("testcase")]
    counts = [sum(case.find(key) is not None for case in cases) for key in ("failure", "error", "skipped")]
    report.append(f"| {suite} | {len(cases)} | {counts[0]} | {counts[1]} | {counts[2]} |")
    if not cases or any(counts):
        failed = True
        print(f"::error::{suite} requires at least one test and zero failed, errored or skipped cases.")

coverage = Path("build/reports/jacoco/test/jacocoTestReport.xml")
if coverage.exists():
    lines = ET.parse(coverage).find("./counter[@type='LINE']")
    if lines is not None:
        covered = int(lines.get("covered"))
        total = covered + int(lines.get("missed"))
        report.extend(["", f"Unit-test line coverage is {covered}/{total} ({covered / max(1, total):.1%}).",
                       "The separate JAR smoke tests run outside this coverage report."])

summary = "\n".join(report)
print(summary)
with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
    print(summary, file=out)
if failed:
    raise SystemExit(1)
