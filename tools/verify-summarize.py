import sys, os, glob, re, collections
import xml.etree.ElementTree as ET
checked = mism = 0; samples = []; roles = collections.Counter()
for f in glob.glob(os.path.join(sys.argv[1], "*Diagnostics.xml")):
    for problem in ET.parse(f).getroot().iter("problem"):
        desc = re.sub(r"\s*#loc\s*$", "", problem.find("description").text or "")
        m = re.match(r"DIAG completionChecked=(\d+) mismatches=(\d+)", desc)
        if m: checked += int(m.group(1)); mism += int(m.group(2))
        if desc.startswith("DIAG mismatch"): samples.append(desc[:150])
        m = re.match(r"DIAG completion@\d+ role=(\S+)", desc)
        if m: roles[m.group(1)] += 1
print("completion checked=%d mismatches=%d; line-end positions by role: %s" % (checked, mism, dict(roles)))
for s in samples[:12]: print("   ", s)
