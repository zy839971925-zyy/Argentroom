#!/usr/bin/env python3
"""A fail-closed, LibRaw-only release qualification reuse pilot."""
# SPDX-License-Identifier: GPL-3.0-only
from __future__ import annotations

from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
import zipfile

import qualification_transport as transport

SCHEMA = "argentroom-libraw-qualification-v1"
JOB = "Reproduce official LibRaw source and relink materials"
OCI = "docker.io/library/python@sha256:2986c55feb36e6cae00fa1fefb454283e4b33f35e75ff8bdd123b134130be301"
ARCHIVE_SHA = "de86b035655accff8d4010f1a221fdf50d353cb7b1422ba26f14a0db92612cfa"
ARCHIVE_URL = "https://www.libraw.org/data/LibRaw-0.22.2.tar.gz"
TRACKED = (
    ".github/workflows/release.yml", "tools/release/libraw_qualification.py",
    "tools/release/qualification_transport.py", "tools/compliance/libraw_bundle.py",
    "lib/libraw", "LICENSE", "NOTICE.md", "docs/LICENSING.md",
    "docs/dependencies/LIBRAW.md", "docs/PRODUCTION_READINESS_PLAN.md",
    "docs/RELEASE_CHECKLIST.md", "app/src/main/assets/legal/argentroom",
    "app/src/main/java/com/argentroom/app/settings/AboutScreen.kt",
    "app/src/test/java/com/argentroom/app/AboutLegalNoticeTest.kt",
)
DOCKER_ENV = {"PATH": "/usr/bin:/bin", "HOME": "/nonexistent", "LANG": "C.UTF-8", "TZ": "UTC"}
DOCKER = ["/usr/bin/docker", "--host", "unix:///var/run/docker.sock"]
CONTAINER_RECIPE = r"""
set -eu
tool=/source/tools/compliance/libraw_bundle.py
python3 -I -B "$tool" audit-route --repo-root /source --require-resolved
for copy in first second; do
    python3 -I -B "$tool" build --repo-root /source --archive /input/archive.tar.gz \
        --output "/out/$copy.zip" --sbom-output "/out/$copy.spdx.json"
done
cmp /out/first.zip /out/second.zip
cmp /out/first.spdx.json /out/second.spdx.json
python3 -I -B "$tool" verify --repo-root /source --bundle /out/first.zip --require-resolved
"""


def canonical(value: object) -> bytes:
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=True).encode("ascii")


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def blob_hash(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def snapshot(root: Path, rev: str, destination: Path) -> list[list[str]]:
    """Materialize raw Git blob bytes; no checkout filters, symlinks or extra files."""
    if not transport.BLOB_RE.fullmatch(rev):
        raise transport.EvidenceError("expected an exact source commit")
    git = ["git", "-C", str(root)]
    records = subprocess.check_output(git + ["ls-tree", "-r", "-z", rev, "--", *TRACKED])
    entries: list[list[str]] = []
    for record in records.split(b"\0")[:-1]:
        left, raw_path = record.split(b"\t", 1)
        mode, kind, blob = left.decode("ascii").split()
        path = raw_path.decode("utf-8")
        p = PurePosixPath(path)
        if kind != "blob" or mode not in ("100644", "100755") or p.is_absolute() or ".." in p.parts:
            raise transport.EvidenceError(f"non-regular LibRaw qualification input: {path}")
        data = subprocess.check_output(git + ["cat-file", "blob", blob])
        target = destination.joinpath(*p.parts)
        target.parent.mkdir(parents=True, exist_ok=True)
        with target.open("xb") as stream:
            stream.write(data)
        entries.append([path, mode, sha(data)])
    names = [entry[0] for entry in entries]
    if not names or not all(any(name == path or name.startswith(path + "/") for name in names) for path in TRACKED):
        raise transport.EvidenceError("missing projected LibRaw input path")
    return sorted(entries)


def runtime_identity() -> dict[str, str]:
    env = os.environ
    image = f'{env.get("ImageOS", "")}-{env.get("ImageVersion", "")}'
    kernel = os.uname()
    if (env.get("LIBRAW_RUNNER_ENV") != "github-hosted" or not transport.IMAGE_RE.fullmatch(image)
            or env.get("RUNNER_ARCH") != "X64"
            or kernel.sysname != "Linux" or kernel.machine != "x86_64"):
        raise transport.EvidenceError("no compatible identified GitHub-hosted Linux/x64 image")
    daemon = subprocess.check_output(
        DOCKER + ["version", "--format",
                  "{{.Client.Version}}|{{.Server.Version}}|{{.Server.KernelVersion}}|{{.Server.Os}}|{{.Server.Arch}}"],
        text=True, env=DOCKER_ENV, timeout=10,
    ).strip()
    if daemon.count("|") != 4 or not daemon.endswith("|linux|amd64"):
        raise transport.EvidenceError("unexpected OCI daemon runtime")
    cpu = Path("/proc/cpuinfo").read_text().split("\n\n", 1)[0]
    flags = {line.split(":", 1)[0].strip(): line.split(":", 1)[1].strip()
             for line in cpu.splitlines() if ":" in line}
    # Exclude volatile frequency, BogoMIPS, hostnames, sockets and job metadata.
    terms = [flags.get(key, "") for key in ("vendor_id", "cpu family", "model", "flags")]
    if not all(terms):
        raise transport.EvidenceError("unknown host CPU feature identity")
    return {"runner_image": image, "runner_environment": env["LIBRAW_RUNNER_ENV"],
            "architecture": kernel.machine, "kernel_release": kernel.release,
            "kernel_version": kernel.version, "oci_runtime": daemon, "cpu_sha256": sha(canonical(terms))}


def input_identity(entries: list[list[str]], runtime: dict[str, str]) -> str:
    return sha(canonical({"schema": SCHEMA, "oci": OCI, "archive_sha256": ARCHIVE_SHA,
                          "archive_url": ARCHIVE_URL, "runner": runtime,
                          "recipe": CONTAINER_RECIPE, "projected_blobs": entries}))


def require_receipt(result: dict, run: str, attempt: str, source: str, inputs: str) -> dict:
    identity = {"schema": SCHEMA, "source_sha": source, "run_id": run, "attempt": attempt,
                "input_sha256": inputs, "archive_sha256": ARCHIVE_SHA, "oci_image": OCI,
                "result": "passed", "execution": "cold"}
    digests = {"bundle_sha256", "spdx_sha256"}
    if set(result) != identity.keys() | digests or any(result.get(k) != v for k, v in identity.items()):
        raise transport.EvidenceError("LibRaw proof is not a passing cold run for these exact inputs")
    for name in digests:
        if not re.fullmatch("[0-9a-f]{64}", str(result[name])):
            raise transport.EvidenceError("invalid LibRaw bundle digest in proof")
    return result


def require_unexpired(meta: dict, now: datetime) -> None:
    deadline = datetime.fromisoformat(meta["expires_at"])
    if deadline.tzinfo is None or deadline <= now or meta.get("expired") is not False:
        raise transport.EvidenceError("expired LibRaw proof")


def require_current_source_clock(projected: Path, now: datetime) -> None:
    """The original audit rejects future timestamps; that predicate is not cacheable."""
    legal = projected / "lib/libraw/compliance"
    spdx = (legal / "spdx-created-at.txt").read_text(encoding="ascii").strip()
    decision = json.loads((legal / "license-decision.json").read_bytes())["recorded_at"]
    for stamp in (spdx, decision):
        instant = datetime.strptime(stamp, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
        if instant > now:
            raise transport.EvidenceError("LibRaw legal source timestamp is in the future")


def require_same_producer_projection(
    root: Path, producer_sha: str, scratch: Path, expected: str, runtime: dict[str, str],
) -> None:
    # A receipt claiming the current key is not enough: the historical workflow,
    # gate/helper code, and legal payload bytes must themselves reproduce the key.
    if input_identity(snapshot(root, producer_sha, scratch), runtime) != expected:
        raise transport.EvidenceError("historical producer's Git input closure does not match")


def find_proof(run: str, source: str, inputs: str, runtime: dict[str, str]) -> dict:
    env = os.environ
    if (env["GITHUB_REPOSITORY"] != transport.REPOSITORY or env["GITHUB_REF"] != transport.MAIN
            or env["GITHUB_EVENT_NAME"] != "workflow_dispatch" or env["GITHUB_SHA"] != source
            or run == env["GITHUB_RUN_ID"]):
        raise transport.EvidenceError("only a distinct reviewed main dispatch can supply release proof")
    root = f"/repos/{transport.REPOSITORY}/actions"
    transport.natural(run, "LibRaw producer run")
    with TemporaryDirectory() as temp:
        p = Path(temp)
        index = p / "api.json"
        workflow = transport.json_api(f"{root}/workflows/release.yml", index)
        producer = transport.json_api(f"{root}/runs/{run}", index)
        producer_sha = producer.get("head_sha", "")
        if not transport.BLOB_RE.fullmatch(producer_sha):
            raise transport.EvidenceError("invalid LibRaw producer source")
        max_attempt = int(transport.matching_prepared_run(producer, run, producer_sha, workflow["id"]))
        subprocess.run(["git", "merge-base", "--is-ancestor", producer_sha, source], check=True)
        require_same_producer_projection(Path.cwd(), producer_sha, p / "producer-inputs", inputs, runtime)
        for attempt in range(max_attempt, 0, -1):
            jobs = transport.json_api(f"{root}/runs/{run}/attempts/{attempt}/jobs?per_page=100", index)
            if jobs["total_count"] != len(jobs["jobs"]) or jobs["total_count"] > 100:
                raise transport.EvidenceError("incomplete LibRaw producer job inventory")
            succeeded = [job for job in jobs["jobs"] if
                         job.get("name") == JOB and job.get("head_sha") == producer_sha
                         and job.get("conclusion") == "success"]
            if len(succeeded) > 1:
                raise transport.EvidenceError("ambiguous LibRaw qualification owner")
            if not succeeded:
                continue
            name = f"libraw-cold-v1-{producer_sha}-{run}-{attempt}"
            candidates = transport.json_api(f"{root}/runs/{run}/artifacts?name={name}&per_page=100", index)
            if candidates["total_count"] == 0 and candidates["artifacts"] == []:
                continue  # A retained success in a re-run need not have produced an archive.
            if candidates["total_count"] != 1 or len(candidates["artifacts"]) != 1:
                raise transport.EvidenceError("ambiguous LibRaw proof artifact")
            item = candidates["artifacts"][0]
            artifact_id = str(transport.natural(item["id"], "LibRaw artifact ID"))
            digest = transport.digest(item["digest"])
            artifact_path = f"{root}/artifacts/{artifact_id}"
            meta = transport.json_api(artifact_path, index)
            transport.read_artifact(meta, run, producer_sha, artifact_id, name, digest)
            require_unexpired(meta, datetime.now(timezone.utc))
            archive = p / "proof.zip"
            transport.api(artifact_path + "/zip", archive)
            if blob_hash(archive) != digest:
                raise transport.EvidenceError("LibRaw receipt archive digest mismatch")
            proof = p / "proof"
            transport.exact_extract(archive, proof)
            got = list(proof.iterdir())
            if len(got) != 1 or got[0].name != "receipt.json" or got[0].stat().st_size > 4096:
                raise transport.EvidenceError("invalid immutable LibRaw receipt inventory")
            result = json.loads(got[0].read_bytes())
            return require_receipt(result, run, str(attempt), producer_sha, inputs)
    raise transport.EvidenceError("no eligible cold LibRaw proof found")


def run_gate(source: str, prior_run: str, out: Path) -> bool:
    """Return True only for a cold run, so reuse can never extend proof lifetime."""
    runtime = runtime_identity()
    with TemporaryDirectory(dir=os.environ["RUNNER_TEMP"]) as temp:
        p = Path(temp)
        projected = p / "source"
        projected.mkdir()
        inputs = input_identity(snapshot(Path.cwd(), source, projected), runtime)
        print(f"LibRaw projected input SHA-256: {inputs}", flush=True)
        if prior_run:
            try:
                require_current_source_clock(projected, datetime.now(timezone.utc))
                result = find_proof(prior_run, source, inputs, runtime)
                print(f"LIBRAW_PROOF_HIT: cold run {result['run_id']} attempt {result['attempt']}", flush=True)
                return False
            except (transport.EvidenceError, ValueError, KeyError, TypeError, OSError,
                    subprocess.SubprocessError, zipfile.BadZipFile) as error:
                print(f"LIBRAW_PROOF_MISS: {error}", flush=True)
        archive = p / "input" / "archive.tar.gz"
        archive.parent.mkdir()
        subprocess.run(
            ["/usr/bin/curl", "--proto", "=https", "--proto-redir", "=https", "--fail", "--location",
             "--retry", "3", "--max-time", "90", "-o", str(archive), ARCHIVE_URL],
            check=True,
        )
        if blob_hash(archive) != ARCHIVE_SHA:
            raise transport.EvidenceError("pinned LibRaw upstream archive bytes differ")
        checked = p / "checked"
        checked.mkdir()
        subprocess.run(
            DOCKER + ["run", "--rm", "--platform", "linux/amd64", "--network", "none",
                      "--read-only", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                      "--pids-limit", "64", "--user", f"{os.getuid()}:{os.getgid()}",
                      "--tmpfs", "/tmp:rw,nosuid,nodev,mode=1777,size=512m", "--env", "TZ=UTC", "--env", "LC_ALL=C.UTF-8",
                      "--mount", f"type=bind,src={projected},dst=/source,readonly",
                      "--mount", f"type=bind,src={archive.parent},dst=/input,readonly",
                      "--mount", f"type=bind,src={checked},dst=/out", "--entrypoint", "/bin/sh",
                      OCI, "-e", "-c", CONTAINER_RECIPE],
            env=DOCKER_ENV, check=True, timeout=180,
        )
        receipt = {"schema": SCHEMA, "source_sha": source, "run_id": os.environ["GITHUB_RUN_ID"],
                   "attempt": os.environ["GITHUB_RUN_ATTEMPT"], "input_sha256": inputs,
                   "archive_sha256": ARCHIVE_SHA, "oci_image": OCI, "result": "passed", "execution": "cold",
                   "bundle_sha256": blob_hash(checked / "first.zip"),
                   "spdx_sha256": blob_hash(checked / "first.spdx.json")}
        out.mkdir()
        (out / "receipt.json").write_bytes(canonical(receipt) + b"\n")
        print(f"LIBRAW_COLD_RESULT: original complete gate passed ({receipt['bundle_sha256']})", flush=True)
    return True


if __name__ == "__main__":
    fresh = run_gate(os.environ["GITHUB_SHA"], os.environ.get("LIBRAW_PREPARED_RUN_ID", ""), Path(sys.argv[1]))
    with Path(os.environ["GITHUB_OUTPUT"]).open("a") as output:
        print(f"cold={'true' if fresh else 'false'}", file=output)
