#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Offline repository checks shared by manual CI and release. No SDK or keys.
set -euo pipefail
cd "$(dirname "$0")/../.."
for suite in compliance parity baseline upstream lab docs wayfinder release; do
  echo "::group::$suite"
  python3 -m unittest discover -s "tools/$suite/tests" -p 'test_*.py'
  echo "::endgroup::"
done
python3 tools/compliance/libraw_bundle.py audit-route --repo-root . --require-resolved
python3 tools/parity/raw_wb_cat_research.py --check
python3 tools/baseline/corpus/make_source.py --check
python3 tools/baseline/bench_report.py tools/baseline/tests/fixtures/capture-gate.json --gate
python3 tools/upstream/gen_upstream_parity.py --check
python3 tools/upstream/derive_profiles.py --check
python3 tools/docs/check_docs_consistency.py
python3 tools/release/check_candidate.py
