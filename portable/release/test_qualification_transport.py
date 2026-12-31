from __future__ import annotations
from product_checkout import PRODUCT_ROOT

import importlib.util
import pathlib
import stat
import tempfile
import unittest
import zipfile

MODULE = (PRODUCT_ROOT / 'tools' / 'release') / "qualification_transport.py"
SPEC = importlib.util.spec_from_file_location("qualification_transport", MODULE)
assert SPEC is not None and SPEC.loader is not None
Q = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(Q)

SHA, DIFFERENT, TREE, DIGEST = "1" * 40, "2" * 40, "3" * 40, "4" * 64
ID = "47"
RUN = "123456"
NAME = "release-candidate-v1.3.11-" + SHA + "-123456-1"

class QualificationTransport(unittest.TestCase):
    def test_preparation_origin_is_official_workflow_success_main_exact_sha(self):
        doc = {"id": int(RUN), "path": Q.PREPARE_WORKFLOW, "workflow_id": 99,
               "head_branch": "main", "head_sha": SHA, "event": "workflow_dispatch",
               "status": "completed", "conclusion": "success", "run_attempt": 2,
               "head_repository": {"full_name": Q.REPOSITORY},
               "repository": {"full_name": Q.REPOSITORY}}
        self.assertEqual("2", Q.matching_prepared_run(doc, RUN, SHA, 99))
        for key, value in (
            ("path", ".github/workflows/arm64-release-shadow.yml"), ("id", 555),
            ("head_branch", "ci/arm64-release-parallel"), ("workflow_id", 100),
            ("head_sha", DIFFERENT), ("event", "push"), ("event", "pull_request"),
            ("status", "in_progress"), ("conclusion", "failure"), ("run_attempt", 0),
            ("head_repository", {"full_name": "fork/Argentroom"}),
            ("repository", {"full_name": "fork/Argentroom"}),
        ):
            with self.subTest(key=key, value=value), self.assertRaises(Q.EvidenceError):
                Q.matching_prepared_run(doc | {key: value}, RUN, SHA, 99)

    def test_stored_artifact_metadata_rejects_wrong_id_sha_run_digest_or_attempt(self):
        base = {"id": int(ID), "name": NAME, "expired": False, "digest": "sha256:" + DIGEST,
                "workflow_run": {"id": int(RUN), "head_sha": SHA}}
        Q.read_artifact(base, RUN, SHA, ID, NAME, DIGEST)
        for key, value in (("id", 48), ("name", NAME[:-1] + "2"), ("expired", True),
                           ("digest", "a" * 64), ("workflow_run", None),
                           ("workflow_run", {"id": int(RUN) + 1, "head_sha": SHA}),
                           ("workflow_run", {"id": int(RUN), "head_sha": DIFFERENT})):
            with self.subTest(key=key), self.assertRaises(Q.EvidenceError):
                Q.read_artifact(base | {key: value}, RUN, SHA, ID, NAME, DIGEST)

    def test_same_run_successful_gates_reuse_prior_attempt_only_with_exact_inputs(self):
        output = {"run_id": RUN, "run_attempt": "1", "source_sha": SHA,
                  "source_tree": TREE, "runner_arch": "X64", "producer_image": "ubuntu24-20261212.50.1",
                  "toolchain_sha256": DIGEST}
        data = {name: {"result": "success", "outputs": output.copy()} for name in Q.GATE_JOBS}
        actual = Q.required_receipts(data, RUN, "2", SHA, TREE)
        self.assertEqual(1, actual["qualify-vulkan-o2"]["producer_attempt"])
        for key, value in (("run_id", "1"), ("run_attempt", "3"), ("run_attempt", "01"),
                           ("source_sha", DIFFERENT), ("source_tree", DIFFERENT),
                           ("runner_arch", "ARM64"), ("producer_image", "ubuntu-latest"),
                           ("toolchain_sha256", None)):
            broken = data | {"qualify-vulkan-o2": {"result": "success", "outputs": output | {key: value}}}
            with self.subTest(key=key), self.assertRaises(Q.EvidenceError):
                Q.required_receipts(broken, RUN, "2", SHA, TREE)
        for reason in ("failure", "skipped", "cancelled"):
            broken = data | {"qualify-vulkan-o2": {"result": reason, "outputs": output}}
            with self.subTest(reason=reason), self.assertRaises(Q.EvidenceError):
                Q.required_receipts(broken, RUN, "2", SHA, TREE)

    def test_archive_rejects_paths_symlinks_duplicate_and_existing_destination(self):
        with tempfile.TemporaryDirectory() as t:
            root = pathlib.Path(t)
            archive, dest = root / "candidate.zip", root / "files"
            for bad in ("../bad.apk", "folder/file.apk", "/etc/passwd"):
                with zipfile.ZipFile(archive, "w") as z:
                    z.writestr(bad, b"bytes")
                with self.assertRaises(Q.EvidenceError):
                    Q.exact_extract(archive, dest)
            info = zipfile.ZipInfo("signed.apk")
            info.create_system = 3
            info.external_attr = (stat.S_IFLNK | 0o777) << 16
            with zipfile.ZipFile(archive, "w") as z:
                z.writestr(info, b"../../other.apk")
            with self.assertRaises(Q.EvidenceError):
                Q.exact_extract(archive, dest)
            with zipfile.ZipFile(archive, "w") as z:
                z.writestr("signed.apk", b"exact")
            Q.exact_extract(archive, dest)
            self.assertEqual(b"exact", (dest / "signed.apk").read_bytes())
            with self.assertRaises(Q.EvidenceError):
                Q.exact_extract(archive, dest)


    def test_an_existing_successful_signature_blocks_new_signing_not_failed_signing(self):
        sha = "b" * 40
        repo = {"full_name": Q.REPOSITORY}
        previous = {
            "id": 4321, "workflow_id": 42, "event": "workflow_dispatch", "head_sha": sha,
            "head_branch": "main", "repository": repo, "head_repository": repo,
            "path": Q.PREPARE_WORKFLOW,
        }
        in_scope = {"total_count": 1, "workflow_runs": [previous]}
        signing_job = {"id": 777, "head_sha": sha,
                       "name": "Sign the exact prequalified candidate once", "conclusion": "failure"}
        Q.require_no_previous_signature(
            in_scope,
            lambda _: {"total_count": 1, "jobs": [signing_job]},
            sha, 42,
        )
        signing_job["conclusion"] = "success"
        with self.assertRaisesRegex(Q.EvidenceError, "production signature"):
            Q.require_no_previous_signature(
                in_scope,
                lambda _: {"total_count": 1, "jobs": [signing_job]},
                sha, 42,
            )
        with self.assertRaisesRegex(Q.EvidenceError, "exhaustively"):
            Q.require_no_previous_signature(
                in_scope,
                lambda _: {"total_count": 101, "jobs": [signing_job]},
                sha, 42,
            )
        with self.assertRaisesRegex(Q.EvidenceError, "out-of-scope"):
            Q.require_no_previous_signature(
                {"total_count": 1, "workflow_runs": [{**previous, "head_branch": "feature"}]},
                lambda _: {"total_count": 0, "jobs": []},
                sha, 42,
            )


    def test_retried_join_can_have_a_cloned_job_row_without_an_artifact(self):
        sha, run, version = "b" * 40, "8742", "v1.3.11"
        hash_ = "a" * 64
        name = f"release-candidate-{version}-{sha}-{run}-1"
        job = {"name": "Seal fully qualified unsigned candidate", "conclusion": "success", "head_sha": sha}
        jobs = {"total_count": 1, "jobs": [job]}
        actual = {
            "id": 222, "name": name, "digest": f"sha256:{hash_}", "expired": False,
            "workflow_run": {"id": 8742, "head_sha": sha},
        }
        calls = []
        def inventory(n):
            calls.append(n)
            return ({"total_count": 1, "artifacts": [actual]} if n == name else
                    {"total_count": 0, "artifacts": []})
        result = Q.sealed_artifact("2", run, sha, version, lambda _: jobs, inventory, lambda _: actual)
        self.assertEqual(result, {"artifact_id": "222", "artifact_digest": hash_,
                                  "producer_attempt": "1", "producer_run": run})
        self.assertEqual(calls, [name[:-1] + "2", name])

    def test_present_but_invalid_newer_artifact_does_not_fall_back(self):
        sha, run, version = "b" * 40, "8742", "v1.3.11"
        job = {"name": "Seal fully qualified unsigned candidate", "conclusion": "success", "head_sha": sha}
        jobs = {"total_count": 1, "jobs": [job]}
        calls = []
        def inventory(n):
            calls.append(n)
            return {"total_count": 1, "artifacts": [{"id": 222, "name": n, "digest": "a" * 64}]}
        name = f"release-candidate-{version}-{sha}-{run}-2"
        invalid = {"id": 222, "name": name, "digest": "a" * 64, "expired": True,
                   "workflow_run": {"id": 8742, "head_sha": sha}}
        with self.assertRaisesRegex(Q.EvidenceError, "expired artifact"):
            Q.sealed_artifact("2", run, sha, version, lambda _: jobs, inventory, lambda _: invalid)
        self.assertEqual(calls, [name])
