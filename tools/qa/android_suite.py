#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify (or initialize) only the read-only Android QA checkout; never changes local edits."""
from pathlib import Path
import argparse
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
SUB = Path("qa/android")


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], text=True).strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("check", "init", "report"))
    parser.add_argument("results", nargs="?", type=Path, help="Gradle test result directory (report only)")
    args = parser.parse_args()
    if (args.mode == "report") != (args.results is not None):
        parser.error("report requires exactly one test results directory")
    # The index, rather than branch tip, is authoritative. Using the index also
    # permits qualification of a staged pin change before committing it.
    entry = git(ROOT, "ls-files", "--stage", str(SUB)).split()
    if len(entry) != 4 or entry[0] != "160000" or entry[2] != "0":
        raise ValueError("QA gitlink missing or conflicted. Use a Git checkout to run the full JVM suite.")
    checkout = ROOT / SUB
    if not (checkout / ".git").exists() and args.mode == "init":
        # Git refuses a conflicting worktree. Never use --force, --remote or recursion.
        subprocess.run(["git", "-C", str(ROOT), "submodule", "update", "--init", "--depth=1",
                        "--checkout", "--", str(SUB)], check=True)
    if not (checkout / ".git").exists():
        raise ValueError("QA not initialized: python3 tools/qa/android_suite.py init")
    if git(checkout, "rev-parse", "HEAD") != entry[1]:
        raise ValueError("QA checkout differs from the product pin. Save any edits, then use git submodule update -- qa/android.")
    if git(checkout, "status", "--porcelain", "--untracked-files=all"):
        raise ValueError("QA checkout has local changes. Commit the suite and stage the corresponding gitlink before qualification.")
    files = git(checkout, "ls-files", "java", "resources").splitlines()
    sources = [f for f in files if f.endswith(".kt") and f.startswith("java/")]
    fixtures = [f for f in files if f.startswith("resources/")]
    if not sources or not fixtures or any(not (checkout / f).is_file() for f in files):
        raise ValueError("QA tree incomplete: Kotlin sources and reference fixture data are required.")
    product = git(ROOT, "rev-parse", "HEAD")
    # A local pin can be qualified before it is committed, but that run must not be
    # presented as evidence for the unmodified product SHA above.
    product_state = git(ROOT, "status", "--porcelain", "--untracked-files=normal")
    source = f"{product} + local changes" if product_state else product
    print(f"Product {source}; Android QA {entry[1]}: "
          f"{len(sources)} Kotlin files, {len(fixtures)} fixture files; QA clean and pinned.")

    if args.mode == "report":
        # Count actual per-test results, not source file count; missing XML is a failed gate.
        cases = [case for f in sorted(args.results.glob("TEST-*.xml"))
                 for case in ET.parse(f).getroot().iter("testcase")]
        skipped = sum(case.find("skipped") is not None for case in cases)
        failed = sum(case.find("failure") is not None or case.find("error") is not None for case in cases)
        executed = len(cases) - skipped
        print(f"JVM results: {executed} executed, {failed} failed, {skipped} skipped.")
        if executed < 1 or failed:
            raise ValueError("Real executed passing test evidence is required.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, ET.ParseError, subprocess.CalledProcessError) as e:
        sys.exit(str(e))
