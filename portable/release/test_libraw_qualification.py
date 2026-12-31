# SPDX-License-Identifier: GPL-3.0-only
from product_checkout import PRODUCT_ROOT
from datetime import datetime, timezone
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str((PRODUCT_ROOT / 'tools' / 'release')))
import libraw_qualification as Q


class LibRawQualification(unittest.TestCase):
    def setUp(self):
        self.source = "a" * 40
        self.branch = {
            "GITHUB_REPOSITORY": Q.transport.REPOSITORY,
            "GITHUB_REF": "refs/heads/main",
            "GITHUB_EVENT_NAME": "workflow_dispatch",
            "GITHUB_SHA": self.source,
            "GITHUB_RUN_ID": "123",
        }
        self.runtime = {"image": "pinned", "cpu": "fixed", "kernel": "release"}
        self.entries = [["LICENSE", "100644", "c" * 64]]
        self.inputs = Q.input_identity(self.entries, self.runtime)
        self.receipt = {
            "schema": Q.SCHEMA, "source_sha": "b" * 40, "run_id": "122", "attempt": "1",
            "input_sha256": self.inputs, "archive_sha256": Q.ARCHIVE_SHA, "oci_image": Q.OCI,
            "result": "passed", "execution": "cold", "bundle_sha256": "d" * 64, "spdx_sha256": "e" * 64,
        }

    def test_exact_cold_receipt_matches_new_sha_only_by_proven_inputs(self):
        result = Q.require_receipt(self.receipt, "122", "1", "b" * 40, self.inputs)
        self.assertEqual("cold", result["execution"])
        for new in (
            Q.input_identity(self.entries, {**self.runtime, "kernel": "drift"}),
            Q.input_identity([["LICENSE", "100644", "5" * 64]], self.runtime),
            Q.input_identity([["LICENSE", "100755", "c" * 64]], self.runtime),
        ):
            self.assertNotEqual(self.inputs, new)
            with self.assertRaises(Q.transport.EvidenceError):
                Q.require_receipt(self.receipt, "122", "1", "b" * 40, new)
        with self.assertRaises(Q.transport.EvidenceError):
            Q.require_receipt({**self.receipt, "execution": "reused"}, "122", "1", "b" * 40, self.inputs)

    def test_actual_expiry_field_and_status_must_both_be_current(self):
        now = datetime(2026, 12, 19, tzinfo=timezone.utc)
        Q.require_unexpired({"expires_at": "2026-12-20T00:00:00Z", "expired": False}, now)
        for val in (
            {"expires_at": "2026-12-18T00:00:00Z", "expired": False},
            {"expires_at": "2026-12-20T00:00:00Z", "expired": True},
            {"expires_at": "2026-12-20T00:00:00", "expired": False},
        ):
            with self.assertRaisesRegex(Q.transport.EvidenceError, "expired"):
                Q.require_unexpired(val, now)

    def test_the_artifact_cannot_claim_inputs_the_producer_tree_did_not_have(self):
        with patch.object(Q, "snapshot", return_value=self.entries):
            Q.require_same_producer_projection(Path("."), "b" * 40, Path("."), self.inputs, self.runtime)
        with patch.object(Q, "snapshot", return_value=[["LICENSE", "100644", "5" * 64]]):
            with self.assertRaisesRegex(Q.transport.EvidenceError, "Git input closure"):
                Q.require_same_producer_projection(Path("."), "b" * 40, Path("."), self.inputs, self.runtime)

    def test_wall_clock_legality_is_not_reused(self):
        import json
        now = datetime(2026, 12, 19, tzinfo=timezone.utc)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            legal = root / "lib/libraw/compliance"
            legal.mkdir(parents=True)
            (legal / "spdx-created-at.txt").write_text("2026-12-18T00:00:00Z\n")
            (legal / "license-decision.json").write_text(json.dumps({"recorded_at": "2026-12-17T00:00:00Z"}))
            Q.require_current_source_clock(root, now)
            (legal / "license-decision.json").write_text(json.dumps({"recorded_at": "2026-12-20T00:00:00Z"}))
            with self.assertRaisesRegex(Q.transport.EvidenceError, "future"):
                Q.require_current_source_clock(root, now)

    def test_unknown_or_self_hosted_runner_never_emits_reusable_proof(self):
        with patch.dict(os.environ, {"LIBRAW_RUNNER_ENV": "self-hosted",
                                    "ImageOS": "ubuntu24", "ImageVersion": "20261219.1",
                                    "RUNNER_ARCH": "X64"}, clear=True):
            with self.assertRaisesRegex(Q.transport.EvidenceError, "identified GitHub-hosted"):
                Q.runtime_identity()

    def test_feature_consumers_and_untrusted_producers_are_rejected_before_receipt(self):
        with patch.dict(os.environ, {**self.branch, "GITHUB_REF": "refs/heads/ci/trial"}, clear=True), patch.object(Q.transport, "json_api") as api:
            with self.assertRaisesRegex(Q.transport.EvidenceError, "distinct reviewed main"):
                Q.find_proof("122", self.source, self.inputs, self.runtime)
            api.assert_not_called()
        upstream = {
            "id": 122, "path": ".github/workflows/release.yml", "workflow_id": 88,
            "head_branch": "main", "head_sha": "b" * 40, "event": "workflow_dispatch",
            "status": "completed", "conclusion": "success", "run_attempt": 1,
            "repository": {"full_name": Q.transport.REPOSITORY},
            "head_repository": {"full_name": Q.transport.REPOSITORY},
        }
        for patchup in (
            {"event": "pull_request"}, {"event": "push"}, {"head_branch": "release"},
            {"path": ".github/workflows/test.yml"}, {"workflow_id": 89},
            {"head_repository": {"full_name": "fork/Argentroom"}}, {"conclusion": "failure"},
        ):
            with patch.dict(os.environ, self.branch, clear=True), patch.object(
                Q.transport, "json_api", side_effect=[{"id": 88}, {**upstream, **patchup}]
            ) as api:
                with self.assertRaises(Q.transport.EvidenceError):
                    Q.find_proof("122", self.source, self.inputs, self.runtime)
                self.assertEqual(2, api.call_count)

    def test_changed_source_projection_is_not_a_cache_miss_for_unrelated_docs(self):
        root = PRODUCT_ROOT
        import subprocess
        commit = subprocess.check_output(["git", "-C", str(root), "rev-parse", "HEAD"], text=True).strip()
        with tempfile.TemporaryDirectory() as directory:
            # The previous branch checkpoint may not yet contain the new pilot.
            # In that case CI still tests the pure decision logic above and the
            # hosted shadow exercises the actual projection after committing.
            p = Path(directory)
            with self.assertRaises(Q.transport.EvidenceError):
                Q.snapshot(root, "refs/heads/main", p / "bad")
            if subprocess.run(["git", "-C", str(root), "cat-file", "-e",
                               f"{commit}:tools/release/libraw_qualification.py"], stderr=subprocess.DEVNULL).returncode == 0:
                files = Q.snapshot(root, commit, p / "projection")
                self.assertGreater(len(files), 100)
                self.assertFalse((p / "projection/.git").exists())
                self.assertTrue((p / "projection/lib/libraw/compliance/license-route.txt").is_file())
                self.assertFalse((p / "projection/README.md").exists())


if __name__ == "__main__":
    unittest.main()
