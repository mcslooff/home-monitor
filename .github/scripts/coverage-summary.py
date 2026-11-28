"""Create a small, numeric PR summary from JaCoCo's project-level counters."""

import json
import os
from pathlib import Path
import xml.etree.ElementTree as ET

report = Path("target/site/jacoco/jacoco.xml")
counters = {
    counter.attrib["type"]: {
        "covered": int(counter.attrib["covered"]),
        "missed": int(counter.attrib["missed"]),
    }
    for counter in ET.parse(report).getroot().findall("counter")
}
metrics = {name: counters[name] for name in ("LINE", "BRANCH", "METHOD", "INSTRUCTION")}
Path("target/site/coverage-summary.json").write_text(
    json.dumps({"schema": 1, "metrics": metrics}), encoding="utf-8"
)

lines = ["## Test coverage", "", "| Metric | Coverage | Covered / total |", "| --- | ---: | ---: |"]
for name, counter in metrics.items():
    total = counter["covered"] + counter["missed"]
    percentage = f"{100 * counter['covered'] / total:.1f}%" if total else "N/A"
    lines.append(f"| {name.title()} | {percentage} | {counter['covered']} / {total} |")
summary = "\n".join(lines) + "\n"
if os.getenv("GITHUB_STEP_SUMMARY"):
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as output:
        output.write(summary)
print(summary)
