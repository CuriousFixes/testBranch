"""Create a JFR profile without initial environment/property/process snapshots."""
import argparse
import os
from pathlib import Path
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("output", type=Path)
parser.add_argument("--phases-only", action="store_true", help="Record only typed TestBranch phases and JFR data-loss notifications")
parser.add_argument("--java-home", type=Path, default=Path(os.environ["JAVA_HOME"]) if os.environ.get("JAVA_HOME") else None)
args = parser.parse_args()
if args.java_home is None:
    parser.error("Set JAVA_HOME or pass --java-home for a Java 21 installation.")
if args.phases_only:
    root = ET.Element("configuration", version="2.0", label="TestBranch typed phases", description="No payload, property or environment snapshots", provider="TestBranch")
    for name in ("jdk.InitialEnvironmentVariable", "jdk.InitialSystemProperty", "jdk.SystemProcess", "jdk.JavaExceptionThrow", "jdk.JavaErrorThrow"):
        event = ET.SubElement(root, "event", name=name); ET.SubElement(event, "setting", name="enabled").text = "false"
    event = ET.SubElement(root, "event", name="io.curiousfixes.testbranch.InfrastructurePhase")
    ET.SubElement(event, "setting", name="enabled").text = "true"
    ET.SubElement(event, "setting", name="threshold").text = "0 ns"
    ET.SubElement(event, "setting", name="stackTrace").text = "false"
    event = ET.SubElement(root, "event", name="jdk.DataLoss"); ET.SubElement(event, "setting", name="enabled").text = "true"
    tree = ET.ElementTree(root)
else:
    tree = ET.parse(args.java_home / "lib/jfr/profile.jfc")
names = {"jdk.InitialEnvironmentVariable", "jdk.InitialSystemProperty", "jdk.SystemProcess"}
found = set()
for event in tree.getroot().findall("event"):
    name = event.get("name")
    if name not in names:
        continue
    setting = event.find("setting[@name='enabled']")
    if setting is None:
        raise SystemExit(f"Missing enabled setting for {name}")
    setting.attrib.pop("control", None)
    setting.text = "false"
    found.add(name)
if found != names:
    raise SystemExit(f"Missing expected sensitive events: {names - found}")
args.output.parent.mkdir(parents=True, exist_ok=True)
tree.write(args.output, encoding="utf-8", xml_declaration=True)
print(f"Created {args.output}; disabled {', '.join(sorted(found))}")
