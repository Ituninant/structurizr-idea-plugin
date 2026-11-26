#!/usr/bin/env python3
"""Summarise the report of the internal diagnostics inspection; called by verify-plugin.sh.

usage: verify-summarize.py <inspection-output-directory>
"""
import collections
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

out = sys.argv[1]
totals = collections.Counter()
roles = collections.Counter()
unresolved = []
mismatches = []
no_elements = []
files = 0

for report in glob.glob(os.path.join(out, "*Diagnostics.xml")):
    for problem in ET.parse(report).getroot().iter("problem"):
        path = (problem.find("file").text or "").replace("file://$PROJECT_DIR$/", "")
        text = re.sub(r"\s*#loc\s*$", "", problem.find("description").text or "")

        m = re.match(r"DIAG file lines=(\d+) keyword=(\d+) assignment=(\d+) relationship=(\d+) block=(\d+) errorElements=(\d+)", text)
        if m:
            files += 1
            for key, value in zip(("lines", "keyword", "assignment", "relationship", "block", "errors"), map(int, m.groups())):
                totals[key] += value

        m = re.match(r"DIAG index visibleElements=(\d+)", text)
        if m and int(m.group(1)) == 0:
            no_elements.append(path)

        m = re.match(r"DIAG references total=(\d+) resolved=(\d+)", text)
        if m:
            totals["references"] += int(m.group(1))
            totals["resolved"] += int(m.group(2))

        if text.startswith("DIAG unresolved "):
            unresolved.append("%s: %s" % (os.path.basename(path), text[len("DIAG unresolved "):]))

        m = re.match(r"DIAG partialTexts parsed=(\d+)", text)
        if m:
            totals["partialTexts"] += int(m.group(1))

        m = re.match(r"DIAG completionChecked=(\d+) mismatches=(\d+)", text)
        if m:
            totals["completionChecked"] += int(m.group(1))
            totals["completionMismatches"] += int(m.group(2))

        if text.startswith("DIAG mismatch "):
            mismatches.append("%s: %s" % (os.path.basename(path), text[len("DIAG mismatch "):]))

        m = re.match(r"DIAG completion@\d+ role=(\S+)", text)
        if m:
            roles[m.group(1)] += 1

if files == 0:
    print("DIAGNOSTICS: no diagnostics report found in %s" % out)
    sys.exit(0)

print("DIAGNOSTICS over %d files: %s" % (files, ", ".join("%s=%d" % (k, totals[k]) for k in
      ("lines", "keyword", "assignment", "relationship", "block", "errors"))))
print("references: total=%d resolved=%d unresolved=%d" % (totals["references"], totals["resolved"], len(unresolved)))
print("partial texts parsed while checking the parser: %d" % totals["partialTexts"])
print("completion: positions checked=%d mismatches=%d; statement ends by role: %s" % (
    totals["completionChecked"], totals["completionMismatches"], dict(roles)))
print("files with no visible elements: %d" % len(no_elements))
for group, title in ((unresolved, "unresolved references"), (mismatches, "completion mismatches"), (no_elements, "files with no visible elements")):
    for line in group[:12]:
        print("  %s: %s" % (title, line[:200]))
    if len(group) > 12:
        print("  %s: ... and %d more" % (title, len(group) - 12))
