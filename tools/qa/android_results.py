# SPDX-License-Identifier: GPL-3.0-or-later
"""Reconcile JUnit XML with the checked-out test sources, without running a test twice."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

# The maintained Kotlin suite uses top-level test classes, some sharing a source
# file. Do not equate file names with classes (e.g. StockPreviewsTest.kt).
_PACKAGE = re.compile(r"^package[ \t]+([\w.]+)", re.M)
_OWNER = re.compile(
    r"^(?:(?:public|internal|private|protected|abstract|open|final|data|sealed|"
    r"value|annotation|enum|actual|expect)[ \t]+)*(?:class|object|interface)[ \t]+(\w+)", re.M)
_TEST = re.compile(r"^[ \t]*@(?:org\.junit\.)?Test\b", re.M)


def required_classes(files):
    """Inventory the top-level JUnit4 classes in the pinned suite, not build/ output."""
    result = set()
    for file in files:
        source = file.read_text(encoding="utf-8")
        if not _TEST.search(source):
            continue  # helpers, providers and fixtures have no JUnit cases
        package = _PACKAGE.search(source)
        declarations = list(_OWNER.finditer(source))
        owners = []
        for idx, declaration in enumerate(declarations):
            end = declarations[idx+1].start() if idx+1 < len(declarations) else len(source)
            if _TEST.search(source, declaration.end(), end):
                owners.append(declaration.group(1))
        if not package or not owners:
            raise ValueError(f"Cannot inventory tests in {file.name}; check its JUnit declarations.")
        result.update(f"{package.group(1)}.{name}" for name in owners)
    if not result:
        raise ValueError("No pinned JUnit classes discovered.")
    return result


def required_journeys(file: Path, classes):
    entries = {line.strip() for line in file.read_text(encoding="utf-8").splitlines()
               if line.strip() and not line.lstrip().startswith("#")}
    if not entries or any(not name or klass not in classes for klass, _, name in
                          (entry.partition("#") for entry in entries)):
        raise ValueError("Mandatory JUnit journeys absent or outside the suite.")
    return entries


def verify_results(directory: Path, expected=None, journeys=None):
    cases = [case for file in sorted(directory.glob("TEST-*.xml"))
             for case in ET.parse(file).getroot().iter("testcase")]
    skipped = sum(case.find("skipped") is not None for case in cases)
    failed = sum(case.find("failure") is not None or case.find("error") is not None for case in cases)
    executed = len(cases) - skipped
    print(f"JVM results: {executed} executed, {failed} failed, {skipped} skipped.")
    if not executed or failed:
        raise ValueError("Real executed passing test evidence is required.")
    if expected is not None:
        # Some external-fixture or snapshot classes legitimately skip every
        # case in an ordinary build. They must still be discovered and shown.
        discovered = {case.get("classname") for case in cases}
        passed = {case.get("classname") + "#" + re.sub(r"\[\d+\]$", "", case.get("name", ""))
                  for case in cases if case.get("classname") and case.find("skipped") is None}
        missing = sorted(expected - discovered)
        print(f"Pinned JUnit classes discovered: {len(expected) - len(missing)}/{len(expected)}.")
        if missing:
            raise ValueError(f"Missing JUnit discovery for {len(missing)} pinned classes: " + ", ".join(missing[:8]))
        absent = sorted(journeys - passed)
        print(f"Mandatory user journeys actually passed: {len(journeys) - len(absent)}/{len(journeys)}.")
        if absent:
            raise ValueError("Missing successful outcomes: " + ", ".join(absent))
