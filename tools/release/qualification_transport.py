#!/usr/bin/env python3
"""Read immutable release evidence from GitHub Actions, failing closed.

SPDX-License-Identifier: GPL-3.0-only
"""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
from urllib.parse import urlencode
import stat
import subprocess
import sys
from tempfile import TemporaryDirectory
import zipfile

REPOSITORY = "zy839971925-zyy/Argentroom"
MAIN = "refs/heads/main"
PREPARE_WORKFLOW = ".github/workflows/release.yml"
GATE_JOBS = {
    "qualify-libraw": ("libraw-qualification",),
    "qualify-native-safety": ("native-safety-sanitizers",),
    "qualify-vulkan-o2": ("software-vulkan-o2",),
    "qualify-vulkan-shipping": ("software-vulkan-shipping",),
    "qualify-cpu-o2": ("o2-exact-engine-parity",),
    "qualify-cpu-shipping": ("shipping-exact-engine-parity",),
}
BLOB_RE = re.compile(r"[0-9a-f]{40}")
DIGEST_RE = re.compile(r"(?:sha256:)?([0-9a-f]{64})")
IMAGE_RE = re.compile(r"ubuntu24-[0-9.]+")
NATURAL_RE = re.compile(r"[1-9][0-9]{0,11}")
MEMBER_RE = re.compile(r"[a-zA-Z0-9][a-zA-Z0-9_.-]{0,100}")

class EvidenceError(ValueError):
    """Evidence is absent, stale, mismatched, or otherwise unusable."""

def natural(value: object, label: str) -> int:
    if not isinstance(value, (str, int)) or not NATURAL_RE.fullmatch(str(value)):
        raise EvidenceError(f"{label}: expected positive unpadded decimal")
    return int(value)

def digest(value: object) -> str:
    match = DIGEST_RE.fullmatch(str(value))
    if not match:
        raise EvidenceError("invalid artifact SHA-256")
    return match.group(1)

def read_artifact(meta: dict, run: str, sha: str, artifact_id: str, name: str, sha256: str) -> None:
    if meta.get("id") != natural(artifact_id, "artifact id") or meta.get("name") != name:
        raise EvidenceError("artifact ID or name differs from producer receipt")
    if meta.get("expired") is not False or digest(meta.get("digest")) != digest(sha256):
        raise EvidenceError("expired artifact or archive digest mismatch")
    identity = meta.get("workflow_run")
    if not isinstance(identity, dict) or identity.get("id") != natural(run, "producer run") or identity.get("head_sha") != sha:
        raise EvidenceError("artifact was produced by a different run or source")

def required_receipts(needs: dict, run: str, attempt: str, sha: str, tree: str) -> dict[str, dict]:
    """Trust only GitHub's named successful dependency jobs, never cache bytes."""
    actual: dict[str, dict] = {}
    newest = natural(attempt, "current attempt")
    for name in GATE_JOBS:
        entry = needs.get(name) or {}
        if entry.get("result") != "success":
            raise EvidenceError(f"missing successful qualification: {name}")
        out = entry.get("outputs") or {}
        producer = natural(out.get("run_attempt"), f"{name} attempt")
        if out.get("run_id") != run or out.get("source_sha") != sha or producer > newest:
            raise EvidenceError(f"mismatched qualification identity: {name}")
        if out.get("source_tree") != tree or not BLOB_RE.fullmatch(tree):
            raise EvidenceError(f"mismatched complete source tree: {name}")
        if not IMAGE_RE.fullmatch(out.get("producer_image", "")) or out.get("runner_arch") != "X64":
            raise EvidenceError(f"missing approved host image/architecture: {name}")
        actual[name] = {
            "producer_attempt": producer,
            "producer_image": out["producer_image"],
            "host_toolchain_sha256": digest(out.get("toolchain_sha256")),
        }
    return actual

def exact_extract(archive: Path, target: Path) -> None:
    if target.exists() or target.is_symlink():
        raise EvidenceError("artifact extraction requires an absent destination")
    with zipfile.ZipFile(archive) as z:
        members = z.infolist()
        names = [p.filename for p in members]
        if not names or len(names) != len(set(names)) or any(
            not MEMBER_RE.fullmatch(p.filename)
            or p.is_dir()
            or stat.S_IFMT(p.external_attr >> 16) not in (0, stat.S_IFREG)
            for p in members
        ) or len(members) > 48 or sum(m.file_size for m in members) > 512 * 1024 * 1024:
            raise EvidenceError("unexpected file inventory or file type in the artifact")
        # All entries are canonical flat regular files, never paths or links.
        target.mkdir(parents=True)
        z.extractall(target)

def api(path: str, target: Path, *, allow_missing: bool = False) -> bool:
    token = os.environ["ACTIONS_TOKEN"]
    if not token or any(x.isspace() for x in token):
        raise EvidenceError("missing Actions read token")
    retry = [] if allow_missing else ["--retry-all-errors"]
    result = subprocess.run(
        ["curl", "--proto", "=https", "--proto-redir", "=https", "--fail", "--silent", "--show-error",
         "--location", "--retry", "3", *retry, "--max-time", "180", "--write-out", "%{http_code}",
         "-H", f"Authorization: Bearer {token}", "-H", "Accept: application/vnd.github+json",
         "-H", "X-GitHub-Api-Version: 2026-03-10",
         "https://api.github.com" + path, "-o", str(target)],
        check=False, stdout=subprocess.PIPE, text=True,
    )
    if allow_missing and result.returncode == 22 and result.stdout == "404":
        return False
    if result.returncode or result.stdout != "200":
        # CalledProcessError would stringify curl arguments containing the token.
        raise EvidenceError(f"GitHub evidence request failed (curl exit {result.returncode})")
    return True

def json_api(path: str, scratch: Path) -> dict:
    api(path, scratch)
    result = json.loads(scratch.read_bytes())
    if not isinstance(result, dict):
        raise EvidenceError("unexpected Actions API response")
    return result

def require_no_previous_signature(workflow_runs: dict, fetch_jobs, source_sha: str, workflow_id: int) -> None:
    """Do not sign a previously signed SHA in a new invocation or a full retry."""
    runs = workflow_runs["workflow_runs"]
    if not isinstance(runs, list) or workflow_runs["total_count"] != len(runs) or len(runs) > 100:
        raise EvidenceError("cannot exhaustively verify signing history")
    for run in runs:
        if (
            run.get("path") != PREPARE_WORKFLOW
            or run.get("workflow_id") != workflow_id
            or run.get("head_sha") != source_sha
            or run.get("head_branch") != "main"
            or run.get("event") != "workflow_dispatch"
            or any((run.get(repo) or {}).get("full_name") != REPOSITORY
                   for repo in ("repository", "head_repository"))
        ):
            raise EvidenceError("GitHub returned out-of-scope signing history")
        jobs = fetch_jobs(natural(run.get("id"), "signing history run"))
        items = jobs["jobs"]
        if not isinstance(items, list) or jobs["total_count"] != len(items) or len(items) > 100:
            raise EvidenceError("cannot exhaustively verify signing attempts")
        for job in items:
            if job.get("name") != "Sign the exact prequalified candidate once":
                continue
            if job.get("head_sha") != source_sha:
                raise EvidenceError("signer history has a missing or mismatched source")
            if job.get("conclusion") == "success":
                raise EvidenceError(
                    "This exact SHA already has a successful production signature. "
                    "Reuse that run's signed bytes; rerun only failed jobs or promote "
                    "the existing prerelease after verifying its APK digest."
                )

def refuse_duplicate_signing() -> None:
    env = os.environ
    if env["GITHUB_REPOSITORY"] != REPOSITORY or env["GITHUB_REF"] != MAIN:
        raise EvidenceError("only the official reviewed release may sign")
    sha = env["GITHUB_SHA"]
    if not BLOB_RE.fullmatch(sha):
        raise EvidenceError("missing reviewed source")
    root = f"/repos/{REPOSITORY}/actions"
    with TemporaryDirectory() as work:
        scratch = Path(work) / "history.json"
        version = env["VERSION"]
        if not re.fullmatch(r"v[0-9]+[.][0-9]+[.][0-9]+", version):
            raise EvidenceError("invalid release version")
        if api(f"/repos/{REPOSITORY}/releases/tags/{version}", scratch, allow_missing=True):
            raise EvidenceError(
                "Release already exists. Verify and promote its exact APK asset, "
                "without dispatching another signing job."
            )
        workflow = json_api(f"{root}/workflows/release.yml", scratch)
        workflow_id = natural(workflow.get("id"), "release workflow ID")
        query = urlencode({"branch": "main", "event": "workflow_dispatch", "head_sha": sha, "per_page": 100})
        history = json_api(f"{root}/workflows/{workflow_id}/runs?{query}", scratch)
        require_no_previous_signature(
            history,
            lambda run: json_api(f"{root}/runs/{run}/jobs?filter=all&per_page=100", scratch),
            sha, workflow_id,
        )

def matching_prepared_run(document: dict, run_id: str, source_sha: str, workflow_id: object) -> str:
    expected = {
        "id": natural(run_id, "qualification run"),
        "path": PREPARE_WORKFLOW,
        "workflow_id": natural(workflow_id, "release workflow ID"),
        "head_branch": "main",
        "head_sha": source_sha,
        "event": "workflow_dispatch",
        "status": "completed",
        "conclusion": "success",
    }
    for key, value in expected.items():
        if document.get(key) != value:
            raise EvidenceError(f"preparation run failed trusted {key} match")
    for field in ("repository", "head_repository"):
        if (document.get(field) or {}).get("full_name") != REPOSITORY:
            raise EvidenceError(f"preparation producer {field} is not the official repository")
    return str(natural(document.get("run_attempt"), "preparation attempt"))

def sealed_artifact(max_attempt: str, run: str, sha: str, version: str,
                    fetch_jobs, fetch_inventory, fetch_metadata) -> dict[str, str]:
    """Find the real immutable seal, not a synthesized retained rerun job row."""
    for attempt in range(natural(max_attempt, "maximum attempt"), 0, -1):
        jobs = fetch_jobs(attempt)
        if jobs["total_count"] != len(jobs["jobs"]) or jobs["total_count"] > 100:
            raise EvidenceError("unexpected qualification job inventory")
        successful = [
            job for job in jobs["jobs"]
            if job.get("name") == "Seal fully qualified unsigned candidate"
            and job.get("conclusion") == "success"
            and job.get("head_sha") == sha
        ]
        if len(successful) > 1:
            raise EvidenceError("ambiguous candidate-producing job")
        if not successful:
            continue
        name = f"release-candidate-{version}-{sha}-{run}-{attempt}"
        inventory = fetch_inventory(name)
        # GitHub can present a completed predecessor as a job on a later
        # failed-jobs rerun without rerunning it. A retained row does not
        # mint an artifact labeled with the consumer attempt.
        if inventory.get("total_count") == 0 and inventory["artifacts"] == []:
            continue
        if (inventory.get("total_count") != 1 or len(inventory["artifacts"]) != 1
                or inventory["artifacts"][0].get("name") != name):
            raise EvidenceError("expected exactly one immutable artifact from the official passing join")
        found = inventory["artifacts"][0]
        artifact_id = str(natural(found.get("id"), "candidate artifact ID"))
        artifact_digest = digest(found.get("digest"))
        # A present but expired or mismatched archive must not downgrade
        # an authenticated lookup to a previously produced artifact.
        read_artifact(fetch_metadata(artifact_id), run, sha, artifact_id, name, artifact_digest)
        return {"artifact_id": artifact_id, "artifact_digest": artifact_digest,
                "producer_attempt": str(attempt), "producer_run": run}
    raise EvidenceError("no successful official join with a matching immutable artifact")

def resolve_prepared() -> dict[str, str]:
    env = os.environ
    if env["GITHUB_REPOSITORY"] != REPOSITORY or env["GITHUB_REF"] != MAIN:
        raise EvidenceError("only the official main workflow can select signing evidence")
    sha, version = env["RELEASE_SHA"], env["VERSION"]
    if sha != env["GITHUB_SHA"] or not BLOB_RE.fullmatch(sha):
        raise EvidenceError("release workflow invocation and reviewed checkout differ")
    run = str(natural(env["PREPARED_RUN_ID"], "prepared run"))
    if run == env["GITHUB_RUN_ID"]:
        raise EvidenceError("cannot source a candidate from the consumer run itself")
    root = f"/repos/{REPOSITORY}/actions"
    with TemporaryDirectory() as work:
        scratch = Path(work) / "api.json"
        workflow = json_api(f"{root}/workflows/release.yml", scratch)
        producer = json_api(f"{root}/runs/{run}", scratch)
        max_attempt = matching_prepared_run(producer, run, sha, workflow.get("id"))
        return sealed_artifact(
            max_attempt, run, sha, version,
            lambda attempt: json_api(f"{root}/runs/{run}/attempts/{attempt}/jobs?per_page=100", scratch),
            lambda name: json_api(f"{root}/runs/{run}/artifacts?name={name}&per_page=100", scratch),
            lambda artifact_id: json_api(f"{root}/artifacts/{artifact_id}", scratch),
        )

def fetch(target: Path) -> None:
    env = os.environ
    if env["GITHUB_REPOSITORY"] != REPOSITORY:
        raise EvidenceError("unexpected Actions artifact repository")
    run, sha = env["PRODUCER_RUN"], env["ARTIFACT_SOURCE_SHA"]
    if not BLOB_RE.fullmatch(sha):
        raise EvidenceError("invalid artifact source SHA")
    artifact_id = str(natural(env["BOUND_ARTIFACT_ID"], "artifact id"))
    expected_name = env["BOUND_ARTIFACT_NAME"]
    if not re.fullmatch(r"[\w.-]+", expected_name):
        raise EvidenceError("invalid artifact name")
    sha256 = digest(env["BOUND_ARTIFACT_DIGEST"])
    path = f"/repos/{REPOSITORY}/actions/artifacts/{artifact_id}"
    with TemporaryDirectory() as directory:
        temp = Path(directory)
        metadata = json_api(path, temp / "artifact.json")
        read_artifact(metadata, run, sha, artifact_id, expected_name, sha256)
        archive = temp / "artifact.zip"
        api(f"{path}/zip", archive)
        with archive.open("rb") as body:
            actual = hashlib.file_digest(body, "sha256").hexdigest()
        if actual != sha256:
            raise EvidenceError("downloaded artifact ZIP bytes do not match producer digest")
        exact_extract(archive, target)

def main(args: list[str]) -> int:
    if args == ["resolve-prepared"]:
        outputs = resolve_prepared()
        with Path(os.environ["GITHUB_OUTPUT"]).open("a") as out:
            for key, value in outputs.items():
                print(f"{key}={value}", file=out)
    elif args == ["refuse-duplicate-signing"]:
        refuse_duplicate_signing()
    elif len(args) == 2 and args[0] == "fetch":
        fetch(Path(args[1]))
    elif len(args) == 3 and args[0] == "gates":
        markers = Path(args[1])
        dependencies = json.loads(os.environ["QUALIFICATION_NEEDS"])
        tree = subprocess.check_output(["git", "rev-parse", "HEAD^{tree}"], text=True).strip()
        actual = required_receipts(dependencies, os.environ["GITHUB_RUN_ID"],
                                   os.environ["GITHUB_RUN_ATTEMPT"], os.environ["RELEASE_SHA"], tree)
        receipt = {"schema": 1, "source": os.environ["RELEASE_SHA"], "complete_git_tree": tree,
                   "producer_run": os.environ["GITHUB_RUN_ID"], "gates": actual}
        Path(args[2]).write_text(json.dumps(receipt, sort_keys=True, indent=2) + "\n", encoding="ascii")
        for name, gates in GATE_JOBS.items():
            for gate in gates:
                (markers / gate).write_bytes(b"PASS\n")
            print(f"{name}: PASS (same source and workflow run, producer attempt {actual[name]['producer_attempt']})")
    else:
        raise EvidenceError("usage: qualification_transport.py resolve-prepared | refuse-duplicate-signing | fetch DIR | gates DIR EVIDENCE_JSON")
    return 0

if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except (EvidenceError, OSError, KeyError, TypeError, subprocess.SubprocessError,
            zipfile.BadZipFile, json.JSONDecodeError) as error:
        print(f"release qualification rejected: {error}", file=sys.stderr)
        sys.exit(2)
