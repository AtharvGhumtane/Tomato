"""Shows each failed test and its reason on the public page of the run, where no GitHub login is needed."""
import glob
import re
import xml.etree.ElementTree as ET


def annotate(title, text):
    text = text.strip()[:3000].replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print(f"::error title={title}::{text}")


shown = 0
for report in sorted(glob.glob("*/target/surefire-reports/TEST-*.xml")):
    for case in ET.parse(report).getroot().iter("testcase"):
        for problem in [*case.findall("failure"), *case.findall("error")]:
            if shown < 8:  # GitHub shows at most 10 per step
                trace = problem.text or ""
                causes = [line for line in trace.splitlines() if line.startswith("Caused by")]
                lines = trace.splitlines()[:6] + causes[-4:]
                name = f"{case.get('classname', '').split('.')[-1]}.{case.get('name')}"
                annotate(re.sub(r"[:,\r\n]", " ", name), "\n".join(line[:400] for line in lines))
            shown += 1

if shown == 0:
    try:
        with open("maven.log", encoding="utf-8", errors="replace") as log:
            errors = [line.strip()[:400] for line in log if line.startswith("[ERROR]")]
    except FileNotFoundError:
        errors = []
    annotate("Build failed without a failed test", "\n".join(errors[:12]) or "No error lines were found")
