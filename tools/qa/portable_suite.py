#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Run the exact pinned desktop QA suites against this product checkout (no SDK)."""
import argparse
import fnmatch
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
PORTABLE = ROOT / "qa" / "android" / "portable"
DEFAULT = ("compliance", "parity", "baseline", "upstream", "lab", "docs", "wayfinder", "release")
DOMAINS = (*DEFAULT, "ci", "quality")


def run_domain(domain, pattern):
    """Isolate domains so equal module names and unittest discovery roots never collide."""
    import unittest
    tests = PORTABLE / domain
    files = sorted(p for p in tests.glob("test_*.py") if fnmatch.fnmatchcase(p.name, pattern))
    if not files:
        raise SystemExit(f"No pinned {domain} modules matched {pattern!r}.")
    sys.path[:0] = [str(PORTABLE), str(ROOT / "tools" / domain), str(ROOT)]
    suite = unittest.TestLoader().discover(str(tests), pattern=pattern)
    count = suite.countTestCases()
    if not count:
        raise SystemExit(f"Zero tests collected in {domain}; not a pass.")
    print(f"{domain}: {len(files)} test modules, {count} collected", flush=True)
    result = unittest.TextTestRunner().run(suite)
    if not result.wasSuccessful() or result.testsRun <= len(result.skipped):
        raise SystemExit(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("domains", nargs="*", metavar="DOMAIN", help=", ".join(DOMAINS))
    parser.add_argument("--pattern", default="test_*.py", help="one file-name pattern")
    parser.add_argument("--init", action="store_true", help="initialize the pinned checkout first")
    parser.add_argument("--worker", action="store_true", help=argparse.SUPPRESS)
    args = parser.parse_args()
    domains = args.domains or DEFAULT
    if any(d not in DOMAINS for d in domains) or len(domains) != len(set(domains)):
        parser.error("unknown or repeated domain")
    if not args.pattern.startswith("test_") or any(c in args.pattern for c in "/\\"):
        parser.error("--pattern must be a test_ file-name pattern")
    os.chdir(ROOT)
    os.environ["ARGENTROOM_PRODUCT_ROOT"] = str(ROOT)
    os.environ["PYTHONDONTWRITEBYTECODE"] = "1"
    if args.worker:
        if len(domains) != 1:
            parser.error("a worker runs one domain")
        run_domain(domains[0], args.pattern)
        return
    subprocess.run([sys.executable, str(ROOT / "tools/qa/android_suite.py"),
                    "init" if args.init else "check"], check=True)
    for domain in domains:
        subprocess.run([sys.executable, "-B", __file__, "--worker", "--pattern",
                        args.pattern, domain], check=True)


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        sys.exit(error.returncode)
