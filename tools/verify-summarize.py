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
samples = collections.Counter()
sample_failures = []
files = 0

for report in glob.glob(os.path.join(out, "*Diagnostics.xml")):
    for problem in ET.parse(report).getroot().iter("problem"):
        path = (problem.find("file").text or "").replace("file://$PROJECT_DIR$/", "")
        text = re.sub(r"\s*#loc\s*$", "", problem.find("description").text or "")

        m = re.match(r"DIAG file lines=(\d+) keyword=(\d+) assignment=(\d+) relationship=(\d+) block=(\d+) script=(\d+) errorElements=(\d+)", text)
        if m:
            files += 1
            keys = ("lines", "keyword", "assignment", "relationship", "block", "script", "errors")
            for key, value in zip(keys, map(int, m.groups())):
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

        # A check written into a DSL sample (see StructurizrSampleChecks): `DIAG sample <file>:<line> ok|FAIL … of […] at "…|…"`
        m = re.match(r"DIAG sample (\S+?):(\d+) (ok|FAIL)(?: (.*?))? of \[(.*?)\](?: at \"(.*)\")?$", text)
        if m:
            samples[m.group(3)] += 1
            if m.group(3) == "FAIL":
                sample_failures.append("%s:%s: %s — expected %s — caret %s" % (m.group(1), m.group(2), m.group(4) or "", m.group(5), m.group(6) or ""))

if files == 0:
    print("DIAGNOSTICS: no diagnostics report found in %s" % out)
    sys.exit(0)

print("DIAGNOSTICS over %d files: %s" % (files, ", ".join("%s=%d" % (k, totals[k]) for k in
      ("lines", "keyword", "assignment", "relationship", "block", "script", "errors"))))
print("references: total=%d resolved=%d unresolved=%d" % (totals["references"], totals["resolved"], len(unresolved)))
print("partial texts parsed while checking the parser: %d" % totals["partialTexts"])
print("completion: positions checked=%d mismatches=%d; statement ends by role: %s" % (
    totals["completionChecked"], totals["completionMismatches"], dict(roles)))
print("samples: checks=%d failed=%d" % (sum(samples.values()), samples["FAIL"]))
print("files with no visible elements: %d" % len(no_elements))
groups = (
    (sample_failures, "sample check failed"),
    (unresolved, "unresolved references"),
    (mismatches, "completion mismatches"),
    (no_elements, "files with no visible elements"),
)
for group, title in groups:
    for line in group[:20]:
        print("  %s: %s" % (title, line[:260]))
    if len(group) > 20:
        print("  %s: ... and %d more" % (title, len(group) - 20))

# Anything left to look at makes the script exit non-zero, so that a caller can rely on it.
sys.exit(1 if sample_failures or unresolved or mismatches or totals["errors"] or totals["completionMismatches"] else 0)
